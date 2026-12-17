package com.example.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AYRAAIApplication
import com.example.MainActivity
import com.example.R
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.voice.AudioSessionDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

private const val TAG = "FloatingOrbService"

class FloatingOrbService : Service() {

    private var windowManager: WindowManager? = null
    private var orbContainer: LinearLayout? = null
    private var orbCanvasView: FloatingWaveformCanvasView? = null
    private var orbLayoutParams: WindowManager.LayoutParams? = null
    private var edgeSnapAnimator: ValueAnimator? = null

    private var isDestroyedBySystem: Boolean = false
    private var overlayHiddenByUser: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var activeForegroundType: Int = -1
    private var voiceWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? AYRAAIApplication
        app?.assistantCoordinator?.initializeOnce()

        when (intent?.action) {
            ACTION_STOP -> {
                overlayHiddenByUser = false
                app?.assistantCoordinator?.endAssistantSession()
                detachOrbOverlay()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_HIDE_ORB -> {
                // Hide floating waveforms ONLY without ending active voice conversation session
                overlayHiddenByUser = true
                app?.assistantCoordinator?.hideFloatingOrbOnly()
                detachOrbOverlay()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                if (snap.isSessionActive && snap.phase != AssistantPhase.SHUTDOWN && !snap.shutdownComplete) {
                    syncForegroundTypeAndNotification(snap)
                    ensureSessionObserver(app)
                    return START_STICKY
                }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_END_SESSION -> {
                overlayHiddenByUser = false
                app?.assistantCoordinator?.endAssistantSession()
                detachOrbOverlay()
                updateNotification(app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot())
                return START_STICKY
            }
            ACTION_PAUSE_SESSION -> {
                app?.assistantCoordinator?.pauseVoiceSession()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            ACTION_RESUME_SESSION -> {
                app?.assistantCoordinator?.resumeFromPause()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            ACTION_STOP_TASK -> {
                app?.assistantCoordinator?.stopActiveAutomationTask()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            ACTION_STOP_READING -> {
                app?.assistantCoordinator?.interruptSpeaking()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            ACTION_READ_SCREEN -> {
                app?.assistantCoordinator?.triggerQuickScreenRead()
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            ACTION_TAP_TO_TALK -> {
                handleTapToTalk(app)
            }
            ACTION_SYNC_SESSION -> {
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
            else -> {
                overlayHiddenByUser = false
                val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
        }

        ensureSessionObserver(app)
        _isRunning.value = true
        return START_STICKY
    }

    private fun handleTapToTalk(app: AYRAAIApplication?) {
        if (app == null) return
        val coordinator = app.assistantCoordinator
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

        if (!hasMic) {
            coordinator.sessionState.startSession()
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_START_LISTENING, true)
            }
            runCatching { startActivity(openIntent) }
            syncForegroundTypeAndNotification(coordinator.sessionState.snapshot.value)
            syncOrbVisibility(coordinator.sessionState.snapshot.value)
            return
        }

        val micFgsOk = tryPromoteToMicrophoneForeground()
        if (!micFgsOk) {
            coordinator.sessionState.startSession()
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_START_LISTENING, true)
            }
            runCatching { startActivity(openIntent) }
            return
        }

        coordinator.startVoiceSession(greetIfFirstTurn = true, preferBackupAi = false)
        val snap = coordinator.sessionState.snapshot.value
        syncOrbVisibility(snap)
        updateNotification(snap)
    }

    private fun ensureSessionObserver(app: AYRAAIApplication?) {
        if (app == null || observerJob != null) return
        observerJob = serviceScope.launch {
            app.sessionStateHolder.snapshot.collect { snap ->
                syncForegroundTypeAndNotification(snap)
                syncOrbVisibility(snap)
            }
        }
    }

    private fun tryPromoteToMicrophoneForeground(): Boolean {
        val notif = buildNotification(
            AssistantSessionSnapshot(
                isSessionActive = true,
                phase = AssistantPhase.LISTENING,
                isMicrophoneLive = true,
                statusText = "শুনছি"
            )
        )
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(ORB_NOTIFICATION_ID, notif, type)
                activeForegroundType = type
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(ORB_NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                activeForegroundType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                startForeground(ORB_NOTIFICATION_ID, notif)
                activeForegroundType = 0
            }
            AudioSessionDiagnostics.recordServiceStatus(
                foregroundServiceActive = true,
                notificationVisible = true
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Cannot capture microphone cleanly from background FGS on this OS; launching foreground activity", e)
            false
        }
    }

    private fun syncForegroundTypeAndNotification(snapshot: AssistantSessionSnapshot) {
        val notif = buildNotification(snapshot)
        // Fix H4: Keep MICROPHONE FGS type throughout the entire active voice conversation loop
        // (LISTENING -> THINKING -> SPEAKING -> LISTENING) so Android 14+ never rejects FGS re-promotion!
        val wantMic = (snapshot.isVoiceConversationActive ||
            snapshot.isMicrophoneLive ||
            snapshot.isAmbientListening ||
            snapshot.isWakeWordActive) &&
            !snapshot.shutdownComplete &&
            snapshot.phase !in setOf(AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        syncVoiceWakeLock(wantMic)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val desiredType = if (wantMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            if (activeForegroundType != desiredType) {
                runCatching {
                    startForeground(ORB_NOTIFICATION_ID, notif, desiredType)
                    activeForegroundType = desiredType
                }.onFailure {
                    runCatching {
                        startForeground(ORB_NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                        activeForegroundType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    }
                }
                return
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val desiredType = if (wantMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            if (activeForegroundType != desiredType) {
                runCatching {
                    if (desiredType != 0) {
                        startForeground(ORB_NOTIFICATION_ID, notif, desiredType)
                    } else {
                        startForeground(ORB_NOTIFICATION_ID, notif)
                    }
                    activeForegroundType = desiredType
                }.onFailure {
                    runCatching {
                        startForeground(ORB_NOTIFICATION_ID, notif)
                        activeForegroundType = 0
                    }
                }
                return
            }
        } else if (activeForegroundType == -1) {
            runCatching {
                startForeground(ORB_NOTIFICATION_ID, notif)
                activeForegroundType = 0
            }
            return
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(ORB_NOTIFICATION_ID, notif)
        AudioSessionDiagnostics.recordServiceStatus(
            foregroundServiceActive = true,
            notificationVisible = true
        )
    }

    private fun buildNotification(snapshot: AssistantSessionSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_START_VOICE_SESSION
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_START_LISTENING, true)
        }
        val openPending = PendingIntent.getActivity(
            this,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val talkIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = ACTION_TAP_TO_TALK
            putExtra(EXTRA_PREFER_BACKUP_AI, false)
        }
        val talkPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                1003,
                talkIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                1003,
                talkIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val pauseIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = ACTION_PAUSE_SESSION
        }
        val pausePending = PendingIntent.getService(
            this,
            1004,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resumeIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = ACTION_RESUME_SESSION
        }
        val resumePending = PendingIntent.getService(
            this,
            1005,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = when {
            snapshot.phase == AssistantPhase.SHUTDOWN || snapshot.shutdownComplete ->
                getString(R.string.orb_mode_shutdown)
            snapshot.phase == AssistantPhase.SLEEPING ->
                getString(R.string.orb_mode_sleeping)
            snapshot.phase == AssistantPhase.PAUSED ->
                snapshot.statusText.ifBlank { "বিরতিতে আছে • চালু করতে ট্যাপ করুন" }
            snapshot.phase == AssistantPhase.SILENT || snapshot.isSilentMode ->
                getString(R.string.orb_mode_silent)
            snapshot.isMicrophoneLive || snapshot.phase == AssistantPhase.LISTENING ->
                "মাইক্রোফোন সক্রিয় • কথা বলুন"
            snapshot.phase == AssistantPhase.USER_INTERRUPTING -> "নতুন কথায় থামানো হয়েছে • শুনছি"
            snapshot.phase == AssistantPhase.INTERRUPTED -> "বাধা দেওয়া হয়েছে • নতুন নির্দেশ শুনছি"
            snapshot.phase == AssistantPhase.RECOVERING -> "মাইক্রোফোন পুনরায় সংযোগ হচ্ছে..."
            snapshot.phase == AssistantPhase.TRANSCRIBING -> "ভয়েস মেসেজ লেখা হচ্ছে..."
            snapshot.phase == AssistantPhase.THINKING -> "AYRA চিন্তা করছে..."
            snapshot.phase == AssistantPhase.WAITING -> snapshot.statusText.ifBlank { "অপেক্ষা করছে..." }
            snapshot.phase == AssistantPhase.SPEAKING -> "AYRA কথা বলছে..."
            snapshot.phase == AssistantPhase.EXECUTING -> "কাজ চলছে..."
            snapshot.phase == AssistantPhase.SUCCESS -> "কাজ সম্পন্ন হয়েছে"
            snapshot.phase == AssistantPhase.ERROR -> snapshot.errorText ?: "সমস্যা হয়েছে"
            snapshot.isAmbientListening -> getString(R.string.orb_mode_ambient)
            snapshot.isWakeWordActive -> getString(R.string.orb_mode_wake_word)
            snapshot.isSessionActive -> "সেশন চালু • কথা বলুন বা স্ক্রিন পড়ুন"
            else -> getString(R.string.orb_notification_text)
        }

        return NotificationCompat.Builder(this, ORB_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.orb_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.orb_tap_to_talk_action), talkPending)
            .addAction(0, getString(R.string.orb_pause_action), pausePending)
            .addAction(0, getString(R.string.orb_resume_action), resumePending)
            .addAction(0, getString(R.string.orb_stop_action), stopPending)
            .build()
    }

    private fun updateNotification(snapshot: AssistantSessionSnapshot) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(ORB_NOTIFICATION_ID, buildNotification(snapshot))
        AudioSessionDiagnostics.recordServiceStatus(
            foregroundServiceActive = true,
            notificationVisible = true
        )
    }

    private fun syncOrbVisibility(snapshot: AssistantSessionSnapshot) {
        if (overlayHiddenByUser ||
            !snapshot.isSessionActive ||
            snapshot.phase == AssistantPhase.SHUTDOWN ||
            snapshot.shutdownComplete ||
            !Settings.canDrawOverlays(this)
        ) {
            detachOrbOverlay()
            return
        }
        ensureOrbAttached()
        orbCanvasView?.updateSnapshot(snapshot)
    }

    private fun ensureOrbAttached() {
        if (!Settings.canDrawOverlays(this)) return
        if (orbContainer != null) return
        val wm = (windowManager ?: getSystemService(Context.WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }
        val metrics = resources.displayMetrics
        val density = metrics.density
        val orbSizePx = (68 * density).toInt()
        val edgeMarginPx = (12 * density).toInt()
        val rightX = (metrics.widthPixels - orbSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)

        val attached = attachWaveformWindow(
            wm = wm,
            orbSizePx = orbSizePx,
            edgeMarginPx = edgeMarginPx,
            initialX = rightX,
            initialY = (210 * density).toInt(),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels
        )
        if (attached != null) {
            orbContainer = attached.first
            orbCanvasView = attached.second
            orbLayoutParams = attached.third
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachWaveformWindow(
        wm: WindowManager,
        orbSizePx: Int,
        edgeMarginPx: Int,
        initialX: Int,
        initialY: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Triple<LinearLayout, FloatingWaveformCanvasView, WindowManager.LayoutParams>? {
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val waveformView = FloatingWaveformCanvasView(this).apply {
            contentDescription = "AYRA AI ভয়েস ওয়েভফর্ম — ট্যাপ করে কথা বলুন বা বিরতি দিন"
            layoutParams = LinearLayout.LayoutParams(orbSizePx, orbSizePx)
        }

        // Single pure textless floating waveform: zero TextViews and zero close/shutdown buttons
        container.addView(waveformView)

        var downX = 0
        var downY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressed = false
        var pendingSingleTap: Runnable? = null
        var lastTapUpAtMs = 0L

        val longPressRunnable = Runnable {
            if (!moved) {
                longPressed = true
                pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                pendingSingleTap = null
                waveformView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val app = application as? AYRAAIApplication
                val currentPhase = app?.sessionStateHolder?.snapshot?.value?.phase
                if (currentPhase == AssistantPhase.SPEAKING) {
                    app.assistantCoordinator.interruptSpeaking()
                } else {
                    app?.assistantCoordinator?.triggerQuickScreenRead()
                }
            }
        }

        waveformView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    edgeSnapAnimator?.cancel()
                    downX = params.x
                    downY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, 550L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    params.x = (downX + dx).coerceIn(0, (screenWidth - orbSizePx).coerceAtLeast(0))
                    params.y = (downY + dy).coerceIn(0, (screenHeight - orbSizePx - 80).coerceAtLeast(0))
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (moved) {
                        val targetX = if (params.x + (orbSizePx / 2) < screenWidth / 2) {
                            edgeMarginPx
                        } else {
                            (screenWidth - orbSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                        }
                        edgeSnapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
                            duration = 220L
                            interpolator = DecelerateInterpolator()
                            addUpdateListener { anim ->
                                params.x = anim.animatedValue as Int
                                runCatching { wm.updateViewLayout(container, params) }
                            }
                            start()
                        }
                    } else if (!longPressed) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapUpAtMs <= 280L) {
                            lastTapUpAtMs = 0L
                            pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                            pendingSingleTap = null
                            val openIntent = Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(EXTRA_START_LISTENING, false)
                            }
                            runCatching { startActivity(openIntent) }
                        } else {
                            lastTapUpAtMs = now
                            val tapRunnable = Runnable {
                                pendingSingleTap = null
                                waveformView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                val app = application as? AYRAAIApplication
                                val coordinator = app?.assistantCoordinator
                                val snap = app?.sessionStateHolder?.snapshot?.value
                                val phase = snap?.phase
                                when {
                                    phase == AssistantPhase.LISTENING ||
                                        phase == AssistantPhase.STARTING ||
                                        (snap?.isVoiceConversationActive == true && phase == AssistantPhase.THINKING) ->
                                        coordinator?.pauseVoiceSession()
                                    phase == AssistantPhase.PAUSED ->
                                        coordinator?.resumeFromPause()
                                    phase == AssistantPhase.SPEAKING ->
                                        coordinator?.interruptSpeaking()
                                    phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN -> {
                                        coordinator?.wakeUpFromSleepOrShutdown()
                                        handleTapToTalk(app)
                                    }
                                    else -> handleTapToTalk(app)
                                }
                            }
                            pendingSingleTap = tapRunnable
                            mainHandler.postDelayed(tapRunnable, 290L)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }
                else -> false
            }
        }

        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                val app = application as? AYRAAIApplication ?: return
                val snap = app.sessionStateHolder.snapshot.value
                if (!isDestroyedBySystem &&
                    !overlayHiddenByUser &&
                    snap.isSessionActive &&
                    snap.phase != AssistantPhase.SHUTDOWN &&
                    !snap.shutdownComplete &&
                    Settings.canDrawOverlays(this@FloatingOrbService) &&
                    orbContainer === container
                ) {
                    mainHandler.postDelayed({
                        if (orbContainer === container) orbContainer = null
                        syncOrbVisibility(app.sessionStateHolder.snapshot.value)
                    }, 350L)
                }
            }
        })

        return runCatching {
            wm.addView(container, params)
            waveformView.startAnimation()
            AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = true)
            Triple(container, waveformView, params)
        }.onFailure {
            AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = false)
            Log.w(TAG, "Could not attach single floating orb overlay", it)
        }.getOrNull()
    }

    private fun detachOrbOverlay() {
        mainHandler.removeCallbacksAndMessages(null)
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null

        orbCanvasView?.stopAnimation()
        orbContainer?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        orbContainer = null
        orbCanvasView = null
        orbLayoutParams = null

        AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = false)
    }

    private fun syncVoiceWakeLock(active: Boolean) {
        if (active) {
            val wl = voiceWakeLock ?: runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ayra:voice_fgs")?.apply {
                    setReferenceCounted(false)
                }
            }.getOrNull().also { voiceWakeLock = it }
            if (wl != null && !wl.isHeld) {
                runCatching { wl.acquire(10L * 60L * 1000L) }
            }
        } else {
            releaseVoiceWakeLock()
        }
    }

    private fun releaseVoiceWakeLock() {
        voiceWakeLock?.let { wl ->
            runCatching { if (wl.isHeld) wl.release() }
        }
        voiceWakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? AYRAAIApplication
        val snap = app?.sessionStateHolder?.snapshot?.value ?: AssistantSessionSnapshot()
        if (!snap.isSessionActive || snap.shutdownComplete || snap.phase == AssistantPhase.SHUTDOWN) {
            releaseVoiceWakeLock()
            detachOrbOverlay()
            stopSelf()
        } else {
            syncForegroundTypeAndNotification(snap)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isDestroyedBySystem = true
        observerJob?.cancel()
        observerJob = null
        serviceScope.cancel()
        releaseVoiceWakeLock()
        detachOrbOverlay()
        _isRunning.value = false
        AudioSessionDiagnostics.recordServiceStatus(
            foregroundServiceActive = false,
            floatingOrbAttached = false,
            notificationVisible = false
        )
        super.onDestroy()
    }

    private class FloatingWaveformCanvasView(
        context: Context
    ) : View(context) {
        private var snapshot = AssistantSessionSnapshot(isSessionActive = true)
        private var phaseTick = 0f
        private var lastFrameDrawMs = 0L
        private val isLowRamDevice: Boolean = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            am?.isLowRamDevice == true
        }.getOrDefault(false)

        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
        }
        private val barRect = RectF()
        private var animator: ValueAnimator? = null

        fun startAnimation() {
            if (animator != null) return
            val frameIntervalMs = if (isLowRamDevice) 85L else 33L
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val now = System.currentTimeMillis()
                    if (now - lastFrameDrawMs >= frameIntervalMs) {
                        lastFrameDrawMs = now
                        phaseTick = it.animatedFraction
                        invalidate()
                    }
                }
                start()
            }
        }

        fun stopAnimation() {
            animator?.cancel()
            animator = null
        }

        fun updateSnapshot(next: AssistantSessionSnapshot) {
            snapshot = next
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = (minOf(width, height) / 2f) - 4f
            val angleRad = phaseTick * (2f * Math.PI.toFloat())

            // Single orb reflecting active voice session + dual user/AI wave colors:
            // Listening/Starting/Interrupting = Cyan/Blue, Speaking = Purple, Thinking/Executing = Amber
            val (accentHex, deepHex) = when (snapshot.phase) {
                AssistantPhase.STARTING,
                AssistantPhase.LISTENING,
                AssistantPhase.USER_INTERRUPTING,
                AssistantPhase.INTERRUPTED -> "#38BDF8" to "#2563EB"
                AssistantPhase.SPEAKING -> "#A855F7" to "#7C3AED"
                AssistantPhase.EXECUTING,
                AssistantPhase.THINKING,
                AssistantPhase.TRANSCRIBING,
                AssistantPhase.RECOVERING -> "#FBBF24" to "#F59E0B"
                AssistantPhase.ERROR -> "#F59E0B" to "#D97706"
                else -> "#38BDF8" to "#1E3A8A"
            }

            val baseRadius = maxR * 0.88f
            corePaint.shader = RadialGradient(
                cx,
                cy,
                baseRadius.coerceAtLeast(1f),
                intArrayOf(
                    Color.parseColor("#0B1120"),
                    Color.parseColor("#0F172A"),
                    Color.parseColor(deepHex)
                ),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, baseRadius, corePaint)

            ringPaint.color = Color.parseColor(accentHex)
            ringPaint.alpha = if (snapshot.isVoiceConversationActive || snapshot.isMicrophoneLive || snapshot.isAiSpeakerActive) 245 else 175
            canvas.drawCircle(cx, cy, baseRadius - 1.5f, ringPaint)

            // Draw unified dual-channel reactive waveform bars inside the SINGLE orb:
            // Left bars track User Voice RMS (cyan) & Right/interleaved bars track AYRA Speaker energy (purple/gold)
            val barCount = 7
            val totalWaveWidth = baseRadius * 1.24f
            val slotW = totalWaveWidth / barCount
            val barW = (slotW * 0.56f).coerceAtLeast(3.5f)
            val startX = cx - (totalWaveWidth / 2f) + ((slotW - barW) / 2f)
            val userEnergy = if (snapshot.isUserMicActive || snapshot.isBargeInMonitoring || snapshot.phase == AssistantPhase.LISTENING) {
                snapshot.micRmsNormalized.coerceIn(0.18f, 1f)
            } else 0.14f
            val speakerEnergy = if (snapshot.isAiSpeakerActive || snapshot.phase == AssistantPhase.SPEAKING) {
                snapshot.speakingEnergy.coerceIn(0.20f, 1f)
            } else 0.14f
            val thinkingEnergy = if (snapshot.phase in setOf(
                    AssistantPhase.STARTING,
                    AssistantPhase.THINKING,
                    AssistantPhase.EXECUTING,
                    AssistantPhase.TRANSCRIBING,
                    AssistantPhase.RECOVERING
                )
            ) 0.54f else 0.14f

            val maxBarH = baseRadius * 1.05f
            val minBarH = baseRadius * 0.22f

            for (i in 0 until barCount) {
                val isSpeakerBar = (i % 2 == 1)
                val barEnergy = when {
                    snapshot.phase == AssistantPhase.SPEAKING && !snapshot.isBargeInMonitoring -> speakerEnergy
                    isSpeakerBar && snapshot.isAiSpeakerActive -> speakerEnergy
                    !isSpeakerBar && (snapshot.isUserMicActive || snapshot.isBargeInMonitoring) -> userEnergy
                    else -> maxOf(userEnergy, speakerEnergy, thinkingEnergy)
                }
                barPaint.color = when {
                    isSpeakerBar && (snapshot.isAiSpeakerActive || snapshot.phase == AssistantPhase.SPEAKING) ->
                        Color.parseColor("#A855F7")
                    else -> Color.parseColor(accentHex)
                }
                barPaint.alpha = 240
                val centerWeight = 1f - (abs(i - (barCount - 1) / 2f) / (barCount / 2f)) * 0.45f
                val waveFactor = 0.42f + 0.58f * abs(sin(angleRad * 2f + i * 0.75f))
                val barH = (minBarH + (maxBarH - minBarH) * barEnergy * centerWeight * waveFactor)
                    .coerceIn(minBarH, maxBarH)
                val left = startX + i * slotW
                val top = cy - barH / 2f
                val bottom = cy + barH / 2f
                barRect.set(left, top, left + barW, bottom)
                canvas.drawRoundRect(barRect, barW / 2f, barW / 2f, barPaint)
            }
        }
    }

    companion object {
        const val ORB_CHANNEL_ID = "ayra_orb_channel"
        const val ORB_NOTIFICATION_ID = 4101
        const val ACTION_STOP = "com.example.overlay.ACTION_STOP_ORB"
        const val ACTION_HIDE_ORB = "com.example.overlay.ACTION_HIDE_ORB"
        const val ACTION_END_SESSION = "com.example.overlay.ACTION_END_SESSION"
        const val ACTION_PAUSE_SESSION = "com.example.overlay.ACTION_PAUSE_SESSION"
        const val ACTION_RESUME_SESSION = "com.example.overlay.ACTION_RESUME_SESSION"
        const val ACTION_STOP_TASK = "com.example.overlay.ACTION_STOP_TASK"
        const val ACTION_STOP_READING = "com.example.overlay.ACTION_STOP_READING"
        const val ACTION_READ_SCREEN = "com.example.overlay.ACTION_READ_SCREEN"
        const val ACTION_TAP_TO_TALK = "com.example.overlay.ACTION_TAP_TO_TALK"
        const val ACTION_SYNC_SESSION = "com.example.overlay.ACTION_SYNC_SESSION"
        const val EXTRA_START_LISTENING = "extra_start_listening"
        const val EXTRA_PREFER_BACKUP_AI = "extra_prefer_backup_ai"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingOrbService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun syncSession(context: Context) {
            if (!_isRunning.value) return
            val intent = Intent(context, FloatingOrbService::class.java).apply {
                action = ACTION_SYNC_SESSION
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOrbService::class.java))
            _isRunning.value = false
        }
    }
}
