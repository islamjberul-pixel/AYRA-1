package com.example.screen

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

private const val TAG = "ScreenCaptureService"
private const val CHANNEL_ID = "ayra_screen_capture_channel"
private const val NOTIF_ID = 4202
private const val ACTION_START_CAPTURE = "com.example.screen.ACTION_START_CAPTURE"
private const val ACTION_STOP_CAPTURE = "com.example.screen.ACTION_STOP_CAPTURE"
private const val EXTRA_RESULT_CODE = "extra_result_code"
private const val EXTRA_RESULT_DATA = "extra_result_data"

sealed interface ScreenFrameCaptureResult {
    data class Success(val bitmap: Bitmap) : ScreenFrameCaptureResult
    data object FlagSecureBlocked : ScreenFrameCaptureResult
    data class Unavailable(val reason: String) : ScreenFrameCaptureResult
}

object ScreenCaptureManager {
    private val _isCaptureActive = MutableStateFlow(false)
    val isCaptureActive: StateFlow<Boolean> = _isCaptureActive.asStateFlow()

    private val _statusMessage = MutableStateFlow("স্ক্রিন ক্যাপচার বন্ধ আছে")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    @Volatile
    private var serviceRef: WeakReference<ScreenCaptureService>? = null

    internal fun attachService(service: ScreenCaptureService) {
        serviceRef = WeakReference(service)
        _isCaptureActive.value = true
        _statusMessage.value = "স্ক্রিন পড়া সক্রিয় আছে"
    }

    internal fun detachService(reason: String = "স্ক্রিন ক্যাপচার বন্ধ হয়েছে") {
        serviceRef = null
        _isCaptureActive.value = false
        _statusMessage.value = reason
    }

    fun startCaptureSession(context: Context, resultCode: Int, data: Intent) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ACTION_START_CAPTURE
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_RESULT_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun stopCaptureSession(context: Context) {
        val intent = Intent(context, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP_CAPTURE
        }
        runCatching { context.startService(intent) }
        _isCaptureActive.value = false
        _statusMessage.value = "স্ক্রিন ক্যাপচার বন্ধ হয়েছে"
    }

    suspend fun captureSingleFrame(): ScreenFrameCaptureResult = withContext(Dispatchers.IO) {
        val service = serviceRef?.get()
            ?: return@withContext ScreenFrameCaptureResult.Unavailable(
                "স্ক্রিন ক্যাপচার চালু নেই। স্ক্রিন পড়তে একবার অনুমতি দিন।"
            )
        service.captureSingleBitmapSafe()
    }
}

class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var captureWidth = 720
    private var captureHeight = 1280
    private var captureDpi = 240

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system/user")
            tearDownProjection("সিস্টেম থেকে স্ক্রিন ক্যাপচার বন্ধ করা হয়েছে")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CAPTURE -> {
                tearDownProjection("ব্যবহারকারী স্ক্রিন ক্যাপচার বন্ধ করেছেন")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START_CAPTURE -> {
                startAsForegroundService()

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    tearDownProjection("স্ক্রিন ক্যাপচার অনুমতি পাওয়া যায়নি")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }

                setupMediaProjection(resultCode, resultData)
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForegroundService() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun setupMediaProjection(resultCode: Int, resultData: Intent) {
        tearDownProjection("পুনরায় শুরু হচ্ছে")
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            ScreenCaptureManager.detachService("MediaProjection চালু করা যায়নি")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val thread = HandlerThread("AyraScreenCaptureThread").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        computeScaledDisplayMetrics()

        // Official Android requirement: register MediaProjection.Callback BEFORE createVirtualDisplay()
        projection.registerCallback(projectionCallback, handler)

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        val display = runCatching {
            projection.createVirtualDisplay(
                "AYRA_Screen_Reader_Display",
                captureWidth,
                captureHeight,
                captureDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        }.getOrNull()

        if (display == null) {
            runCatching { reader.close() }
            runCatching { projection.unregisterCallback(projectionCallback) }
            runCatching { projection.stop() }
            ScreenCaptureManager.detachService("VirtualDisplay তৈরি করা যায়নি")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
        ScreenCaptureManager.attachService(this)
    }

    /**
     * Captures a single on-demand frame. Never runs continuous frame callbacks or records video.
     */
    fun captureSingleBitmapSafe(): ScreenFrameCaptureResult {
        val reader = imageReader ?: return ScreenFrameCaptureResult.Unavailable("স্ক্রিন ক্যাপচার সেশন প্রস্তুত নয়।")
        var image: Image? = null
        return try {
            // Drain any stale frame first, then acquire the latest rendered frame
            repeat(6) {
                val next = reader.acquireLatestImage()
                if (next != null) {
                    image?.close()
                    image = next
                } else {
                    Thread.sleep(50L)
                }
            }
            val acquired = image ?: return ScreenFrameCaptureResult.Unavailable("এই মুহূর্তে স্ক্রিন ফ্রেম পাওয়া যায়নি।")
            val planes = acquired.planes
            val buffer = planes[0].buffer
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val rowPadding = rowStride - pixelStride * acquired.width

            val rawBitmap = Bitmap.createBitmap(
                acquired.width + rowPadding / pixelStride,
                acquired.height,
                Bitmap.Config.ARGB_8888
            )
            rawBitmap.copyPixelsFromBuffer(buffer)

            val cropped = if (rawBitmap.width != acquired.width) {
                Bitmap.createBitmap(rawBitmap, 0, 0, acquired.width, acquired.height).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            if (SecureScreenGuard.isAllBlackSecureBitmap(cropped)) {
                cropped.recycle()
                ScreenFrameCaptureResult.FlagSecureBlocked
            } else {
                ScreenFrameCaptureResult.Success(cropped)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Single frame capture failed", t)
            ScreenFrameCaptureResult.Unavailable("স্ক্রিন ছবি পড়া যায়নি: ${t.localizedMessage ?: "মেমোরি সীমা"}")
        } finally {
            runCatching { image?.close() }
        }
    }

    private fun computeScaledDisplayMetrics() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        // Cap width <= 720px to keep RAM & CPU footprint very light on Nokia C30
        val scale = if (rawW > 720) 720f / rawW.toFloat() else 1f
        captureWidth = (rawW * scale).toInt().coerceAtLeast(360)
        captureHeight = (rawH * scale).toInt().coerceAtLeast(480)
        captureDpi = metrics.densityDpi.coerceIn(120, 320)
    }

    private fun tearDownProjection(reason: String) {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        mediaProjection?.let { mp ->
            runCatching { mp.unregisterCallback(projectionCallback) }
            runCatching { mp.stop() }
        }
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        ScreenCaptureManager.detachService(reason)
    }

    override fun onDestroy() {
        tearDownProjection("স্ক্রিন ক্যাপচার বন্ধ হয়েছে")
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.screen_capture_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.screen_capture_channel_desc)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            31,
            Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP_CAPTURE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.screen_capture_notif_title))
            .setContentText(getString(R.string.screen_capture_notif_text))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.screen_capture_stop_action), stopIntent)
            .build()
    }
}
