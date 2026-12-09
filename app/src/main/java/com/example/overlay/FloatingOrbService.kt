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
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AYRAAIApplication
import com.example.MainActivity
import com.example.R
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.session.AssistantSessionStateHolder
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
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "FloatingOrbService"

class FloatingOrbService : Service() {

    private var windowManager: WindowManager? = null
    private var orbContainer: LinearLayout? = null
    private var orbCanvasView: FloatingOrbCanvasView? = null
    private var transcriptPillView: TextView? = null
    private var expandedPanelView: LinearLayout? = null
    private var panelAyraSpeakingView: TextView? = null
    private var panelUserHearingView: TextView? = null
    private var panelTaskProgressView: TextView? = null
    private var panelPauseResumeBtn: TextView? = null
    private var isPanelExpanded: Boolean = false
    private var isDestroyedBySystem: Boolean = false
    private var layoutParams: WindowManager.LayoutParams? = null
    private var edgeSnapAnimator: ValueAnimator? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var activeForegroundType: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? AYRAAIApplication
        app?.assistantCoordinator?.initializeOnce()

        when (intent?.action) {
            ACTION_STOP -> {
                app?.assistantCoordinator?.endAssistantSession()
                detachOrbOverlay()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_HIDE_ORB -> {
                app?.assistantCoordinator?.hideFloatingOrbOnly()
                detachOrbOverlay()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_END_SESSION -> {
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

        // Request microphone FGS type only when explicitly activated by user tap/long-press
        val micFgsOk = tryPromoteToMicrophoneForeground()
        if (!micFgsOk) {
            // Android 14+ fallback: bring MainActivity to foreground so mic capture is permitted
            coordinator.sessionState.startSession()
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_START_LISTENING, true)
            }
            runCatching { startActivity(openIntent) }
            return
        }

        coordinator.startVoiceSession(greetIfFirstTurn = true)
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
                statusText = "কথা বলুন"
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
        val wantMic = (snapshot.isMicrophoneLive || snapshot.isAmbientListening || snapshot.isWakeWordActive) &&
            !snapshot.shutdownComplete &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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

        val secondaryAction = when {
            snapshot.phase == AssistantPhase.PAUSED -> ACTION_RESUME_SESSION
            snapshot.phase == AssistantPhase.SPEAKING -> ACTION_STOP_READING
            snapshot.isTaskRunning -> ACTION_STOP_TASK
            else -> ACTION_PAUSE_SESSION
        }
        val secondaryIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = secondaryAction
        }
        val secondaryPending = PendingIntent.getService(
            this,
            1005,
            secondaryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val secondaryLabel = when (secondaryAction) {
            ACTION_RESUME_SESSION -> getString(R.string.orb_resume_action)
            ACTION_STOP_READING -> getString(R.string.orb_stop_reading_action)
            ACTION_STOP_TASK -> getString(R.string.orb_stop_task_action)
            else -> getString(R.string.orb_pause_action)
        }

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
            .addAction(0, secondaryLabel, secondaryPending)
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
        if (!snapshot.isSessionActive ||
            snapshot.phase == AssistantPhase.SHUTDOWN ||
            snapshot.shutdownComplete ||
            !Settings.canDrawOverlays(this)
        ) {
            detachOrbOverlay()
            return
        }
        ensureOrbAttached()
        orbCanvasView?.updateSnapshot(snapshot)
        updateFloatingTranscriptPill(snapshot)
    }

    private fun updateFloatingTranscriptPill(snapshot: AssistantSessionSnapshot) {
        val pill = transcriptPillView ?: return
        val formattedTranscript = AssistantSessionStateHolder.buildTranscriptCardText(snapshot)
        val displayText = when {
            formattedTranscript.isNotBlank() -> formattedTranscript
            snapshot.queuedCommandsCount > 0 ->
                "অপেক্ষমাণ: ${snapshot.queuedCommandsCount}টি • ${snapshot.queuedCommandPreview}"
            snapshot.phase == AssistantPhase.LISTENING -> "কথা বলুন"
            snapshot.phase == AssistantPhase.INTERRUPTED -> "নতুন নির্দেশ শুনছি..."
            snapshot.phase == AssistantPhase.RECOVERING -> "মাইক্রোফোন রিকভার হচ্ছে..."
            snapshot.phase == AssistantPhase.TRANSCRIBING -> "ভয়েস লেখা হচ্ছে..."
            snapshot.phase == AssistantPhase.THINKING -> "চিন্তা করছি..."
            snapshot.phase == AssistantPhase.WAITING -> snapshot.statusText.ifBlank { "অপেক্ষা করছে..." }
            snapshot.phase == AssistantPhase.PAUSED -> snapshot.statusText.ifBlank { "বিরতিতে আছে" }
            snapshot.phase == AssistantPhase.EXECUTING -> snapshot.statusText.ifBlank { "কাজ চলছে..." }
            snapshot.phase == AssistantPhase.SPEAKING ->
                snapshot.liveCaptionText.ifBlank { snapshot.statusText }.take(90)
            snapshot.phase == AssistantPhase.ERROR ->
                snapshot.errorText?.take(80).orEmpty()
            else -> ""
        }
        if (displayText.isBlank() && !isPanelExpanded) {
            pill.visibility = View.GONE
        } else {
            pill.text = if (isPanelExpanded) "AYRA প্যানেল ▲" else "${displayText.ifBlank { "AYRA নিয়ন্ত্রণ" }} ▾"
            pill.visibility = View.VISIBLE
        }

        // Keep 3 expandable panel sections synced: AYRA বলছে / আপনি বলছেন / চলমান কাজ
        val ayraSays = snapshot.liveCaptionText.ifBlank {
            if (snapshot.phase == AssistantPhase.SPEAKING) snapshot.statusText else "প্রস্তুত"
        }
        val userHearing = snapshot.livePartialTranscript.ifBlank {
            snapshot.liveFinalTranscript.ifBlank {
                if (snapshot.phase == AssistantPhase.LISTENING) "শুনছি..." else "—"
            }
        }
        val runningTask = when {
            snapshot.phase == AssistantPhase.EXECUTING -> snapshot.statusText.ifBlank { "কাজ চলছে..." }
            snapshot.phase == AssistantPhase.INTERRUPTED -> "বাধা শনাক্ত — পুনরায় শুনছে"
            snapshot.phase == AssistantPhase.RECOVERING -> "মাইক্রোফোন অটো-রিকভারি চলছে..."
            snapshot.phase == AssistantPhase.PAUSED -> "বিরতিতে: ${snapshot.statusText}"
            snapshot.phase == AssistantPhase.TRANSCRIBING -> "ভয়েস মেসেজ ট্রান্সক্রাইব হচ্ছে..."
            snapshot.phase == AssistantPhase.WAITING -> snapshot.statusText.ifBlank { "অপেক্ষা করছে..." }
            snapshot.queuedCommandsCount > 0 -> "অপেক্ষমাণ (${snapshot.queuedCommandsCount}): ${snapshot.queuedCommandPreview}"
            snapshot.isTaskRunning -> snapshot.statusText.ifBlank { "স্বয়ংক্রিয় কাজ সক্রিয়" }
            else -> "কোনো সক্রিয় টাস্ক নেই"
        }
        panelAyraSpeakingView?.text = "AYRA বলছে: $ayraSays"
        panelUserHearingView?.text = "আপনি বলছেন: $userHearing"
        panelTaskProgressView?.text = "চলমান কাজ: $runningTask"
        panelPauseResumeBtn?.text = if (snapshot.phase == AssistantPhase.PAUSED) "▶ চালু" else "⏸ বিরতি"
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureOrbAttached() {
        if (orbContainer != null) return
        if (!Settings.canDrawOverlays(this)) return

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val metrics = resources.displayMetrics
        val density = metrics.density
        val orbSizePx = (66 * density).toInt()
        val edgeMarginPx = (12 * density).toInt()
        val minTouchPx = (48 * density).toInt()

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
            x = edgeMarginPx
            y = (200 * density).toInt()
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val orbView = FloatingOrbCanvasView(this).apply {
            contentDescription = "AYRA AI ভাসমান অর্ভ — ট্যাপ করে কথা বলুন, ডাবল ট্যাপে অ্যাপ খুলুন"
            layoutParams = LinearLayout.LayoutParams(orbSizePx, orbSizePx)
        }

        val transcriptBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(Color.parseColor("#DC0E1428"))
            setStroke((1.2f * density).toInt(), Color.parseColor("#995CE1FF"))
        }

        val expandedPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.parseColor("#F00C1226"))
                setStroke((1.4f * density).toInt(), Color.parseColor("#AA9378FF"))
            }
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                (236 * density).toInt(),
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * density).toInt()
            }
        }

        fun makePanelSectionText(colorHex: String): TextView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor(colorHex))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (2 * density).toInt(), 0, (4 * density).toInt())
        }

        val ayraSec = makePanelSectionText("#E0F2FE").apply { text = "AYRA বলছে: প্রস্তুত" }
        val userSec = makePanelSectionText("#67E8F9").apply { text = "আপনি বলছেন: —" }
        val taskSec = makePanelSectionText("#C4B5FD").apply { text = "চলমান কাজ: কোনো সক্রিয় টাস্ক নেই" }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (4 * density).toInt()
            }
        }

        fun makeActionChip(label: String, strokeHex: String, onClickAction: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minWidth = minTouchPx
                minHeight = minTouchPx
                setPadding((8 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(Color.parseColor("#CC1E293B"))
                    setStroke((1f * density).toInt(), Color.parseColor(strokeHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    minTouchPx,
                    1f
                ).apply {
                    marginEnd = (4 * density).toInt()
                }
                setOnClickListener { onClickAction() }
            }
        }

        val pauseResumeBtn = makeActionChip("⏸ বিরতি", "#F59E0B") {
            val app = application as? AYRAAIApplication ?: return@makeActionChip
            if (app.sessionStateHolder.snapshot.value.phase == AssistantPhase.PAUSED) {
                app.assistantCoordinator.resumeFromPause()
            } else {
                app.assistantCoordinator.pauseVoiceSession()
            }
        }
        val stopTaskBtn = makeActionChip("⏹ থামান", "#F87171") {
            val app = application as? AYRAAIApplication ?: return@makeActionChip
            app.assistantCoordinator.stopActiveAutomationTask()
            app.assistantCoordinator.interruptSpeaking()
        }

        // Permanent Orb Persistence: no Close / Stop Service button inside Floating Orb overlay
        controlsRow.addView(pauseResumeBtn)
        controlsRow.addView(stopTaskBtn)
        expandedPanel.addView(ayraSec)
        expandedPanel.addView(userSec)
        expandedPanel.addView(taskSec)
        expandedPanel.addView(controlsRow)

        val transcriptPill = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#F1F5F9"))
            maxWidth = (220 * density).toInt()
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minHeight = minTouchPx
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            background = transcriptBg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (4 * density).toInt()
            }
            setOnClickListener {
                isPanelExpanded = !isPanelExpanded
                expandedPanel.visibility = if (isPanelExpanded) View.VISIBLE else View.GONE
                val app = application as? AYRAAIApplication
                app?.sessionStateHolder?.snapshot?.value?.let { updateFloatingTranscriptPill(it) }
            }
        }

        container.addView(orbView)
        container.addView(transcriptPill)
        container.addView(expandedPanel)

        var initialX = 0
        var initialY = 0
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
                orbView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val app = application as? AYRAAIApplication
                val currentPhase = app?.sessionStateHolder?.snapshot?.value?.phase
                if (currentPhase == AssistantPhase.SPEAKING) {
                    app.assistantCoordinator.interruptSpeaking()
                } else {
                    app?.assistantCoordinator?.triggerQuickScreenRead()
                }
            }
        }

        orbView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    edgeSnapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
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
                    params.x = (initialX + dx).coerceIn(0, (metrics.widthPixels - orbSizePx).coerceAtLeast(0))
                    params.y = (initialY + dy).coerceIn(0, (metrics.heightPixels - orbSizePx - 80).coerceAtLeast(0))
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (moved) {
                        val screenW = metrics.widthPixels
                        val targetX = if (params.x + (orbSizePx / 2) < screenW / 2) {
                            edgeMarginPx
                        } else {
                            (screenW - orbSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                        }
                        edgeSnapAnimator?.cancel()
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
                            // Double-tap -> open MainActivity cleanly
                            lastTapUpAtMs = 0L
                            pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                            pendingSingleTap = null
                            val openIntent = Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(EXTRA_START_LISTENING, false)
                            }
                            runCatching { startActivity(openIntent) }
                        } else {
                            // Single-tap -> directly toggle Listening over current app without leaving it!
                            lastTapUpAtMs = now
                            val tapRunnable = Runnable {
                                pendingSingleTap = null
                                orbView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                val app = application as? AYRAAIApplication
                                val coordinator = app?.assistantCoordinator
                                val phase = app?.sessionStateHolder?.snapshot?.value?.phase
                                when (phase) {
                                    AssistantPhase.LISTENING -> coordinator?.stopVoiceInput()
                                    AssistantPhase.SPEAKING -> {
                                        // Full-duplex smart interruption: listen for interrupt phrase or next queued command
                                        handleTapToTalk(app)
                                    }
                                    AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN -> {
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
                    snap.isSessionActive &&
                    snap.phase != AssistantPhase.SHUTDOWN &&
                    !snap.shutdownComplete &&
                    Settings.canDrawOverlays(this@FloatingOrbService) &&
                    orbContainer === container
                ) {
                    mainHandler.postDelayed({
                        orbContainer = null
                        syncOrbVisibility(app.sessionStateHolder.snapshot.value)
                    }, 350L)
                }
            }
        })

        runCatching {
            wm.addView(container, params)
            orbContainer = container
            orbCanvasView = orbView
            transcriptPillView = transcriptPill
            expandedPanelView = expandedPanel
            panelAyraSpeakingView = ayraSec
            panelUserHearingView = userSec
            panelTaskProgressView = taskSec
            panelPauseResumeBtn = pauseResumeBtn
            layoutParams = params
            orbView.startAnimation()
            AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = true)
        }.onFailure {
            AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = false)
            Log.w(TAG, "Could not attach overlay orb", it)
        }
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
        transcriptPillView = null
        expandedPanelView = null
        panelAyraSpeakingView = null
        panelUserHearingView = null
        panelTaskProgressView = null
        panelPauseResumeBtn = null
        isPanelExpanded = false
        AudioSessionDiagnostics.recordServiceStatus(floatingOrbAttached = false)
    }

    override fun onDestroy() {
        isDestroyedBySystem = true
        observerJob?.cancel()
        observerJob = null
        serviceScope.cancel()
        detachOrbOverlay()
        _isRunning.value = false
        AudioSessionDiagnostics.recordServiceStatus(
            foregroundServiceActive = false,
            floatingOrbAttached = false,
            notificationVisible = false
        )
        super.onDestroy()
    }

    private class FloatingOrbCanvasView(context: Context) : View(context) {
        private var snapshot = AssistantSessionSnapshot(isSessionActive = true)
        private var phaseTick = 0f
        private var lastFrameDrawMs = 0L
        private val isLowRamDevice: Boolean = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            am?.isLowRamDevice == true
        }.getOrDefault(false)

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        private val secondaryRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4.5f
        }
        private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val glyphFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 220
        }
        private val arcRect = RectF()
        private val ovalRect = RectF()

        private var animator: ValueAnimator? = null

        fun startAnimation() {
            if (animator != null) return
            val frameIntervalMs = if (isLowRamDevice) 85L else 33L
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2400L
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

        private fun drawMinimalMicrophone(canvas: Canvas, cx: Float, cy: Float, baseRadius: Float, alphaVal: Int = 255) {
            val mw = baseRadius * 0.21f
            val mh = baseRadius * 0.30f
            glyphFillPaint.color = Color.WHITE
            glyphFillPaint.alpha = alphaVal
            ovalRect.set(cx - mw, cy - mh * 1.05f, cx + mw, cy + mh * 0.35f)
            canvas.drawRoundRect(ovalRect, mw, mw, glyphFillPaint)

            glyphPaint.color = Color.WHITE
            glyphPaint.alpha = alphaVal
            glyphPaint.strokeWidth = (baseRadius * 0.10f).coerceAtLeast(2.4f)
            val standR = mw * 1.45f
            ovalRect.set(cx - standR, cy - mh * 0.2f, cx + standR, cy + mh * 0.78f)
            canvas.drawArc(ovalRect, 12f, 156f, false, glyphPaint)
            canvas.drawLine(cx, cy + mh * 0.78f, cx, cy + mh * 1.15f, glyphPaint)
            canvas.drawLine(cx - mw * 0.9f, cy + mh * 1.15f, cx + mw * 0.9f, cy + mh * 1.15f, glyphPaint)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = (minOf(width, height) / 2f) - 6f
            val angleRad = phaseTick * (2f * Math.PI.toFloat())

            val baseRadius = when (snapshot.phase) {
                AssistantPhase.IDLE -> maxR * (0.76f + 0.04f * sin(angleRad))
                AssistantPhase.LISTENING -> maxR * (0.72f + 0.14f * snapshot.micRmsNormalized)
                AssistantPhase.TRANSCRIBING -> maxR * (0.74f + 0.04f * sin(angleRad * 2f))
                AssistantPhase.THINKING -> maxR * 0.76f
                AssistantPhase.SPEAKING -> maxR * (0.74f + 0.15f * snapshot.speakingEnergy)
                AssistantPhase.EXECUTING -> maxR * 0.75f
                AssistantPhase.INTERRUPTED -> maxR * (0.75f + 0.05f * sin(angleRad * 3f))
                AssistantPhase.RECOVERING -> maxR * (0.73f + 0.04f * sin(angleRad * 2f))
                AssistantPhase.WAITING -> maxR * (0.73f + 0.03f * sin(angleRad))
                AssistantPhase.PAUSED -> maxR * 0.71f
                AssistantPhase.SUCCESS -> maxR * (0.78f + 0.04f * sin(angleRad * 2f))
                AssistantPhase.ERROR -> maxR * (0.75f + 0.05f * sin(angleRad * 3f))
                AssistantPhase.SILENT -> maxR * 0.72f
                AssistantPhase.SLEEPING -> maxR * (0.68f + 0.02f * sin(angleRad * 0.5f))
                AssistantPhase.SHUTDOWN -> maxR * 0.64f
            }

            val colors = when (snapshot.phase) {
                AssistantPhase.LISTENING -> intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#2563EB"), Color.parseColor("#0A0F24"))
                AssistantPhase.TRANSCRIBING -> intArrayOf(Color.parseColor("#A855F7"), Color.parseColor("#38BDF8"), Color.parseColor("#0A0F24"))
                AssistantPhase.THINKING -> intArrayOf(Color.parseColor("#C084FC"), Color.parseColor("#7C3AED"), Color.parseColor("#0A0F24"))
                AssistantPhase.SPEAKING -> intArrayOf(Color.parseColor("#D946EF"), Color.parseColor("#428DFF"), Color.parseColor("#0A0F24"))
                AssistantPhase.EXECUTING -> intArrayOf(Color.parseColor("#5CE1FF"), Color.parseColor("#9378FF"), Color.parseColor("#0A0F24"))
                AssistantPhase.INTERRUPTED -> intArrayOf(Color.parseColor("#F43F5E"), Color.parseColor("#9333EA"), Color.parseColor("#0A0F24"))
                AssistantPhase.RECOVERING -> intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0EA5E9"), Color.parseColor("#0A0F24"))
                AssistantPhase.WAITING -> intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#6366F1"), Color.parseColor("#0A0F24"))
                AssistantPhase.PAUSED -> intArrayOf(Color.parseColor("#F59E0B"), Color.parseColor("#B45309"), Color.parseColor("#181004"))
                AssistantPhase.SUCCESS -> intArrayOf(Color.parseColor("#34D399"), Color.parseColor("#5CE1FF"), Color.parseColor("#0A0F24"))
                AssistantPhase.ERROR -> intArrayOf(Color.parseColor("#FF7B72"), Color.parseColor("#F85149"), Color.parseColor("#1B0C0C"))
                AssistantPhase.SILENT -> intArrayOf(Color.parseColor("#64748B"), Color.parseColor("#334155"), Color.parseColor("#0A0F24"))
                AssistantPhase.SLEEPING -> intArrayOf(Color.parseColor("#7C6AF2"), Color.parseColor("#2A225A"), Color.parseColor("#080B18"))
                AssistantPhase.SHUTDOWN -> intArrayOf(Color.parseColor("#334155"), Color.parseColor("#1E293B"), Color.parseColor("#090C14"))
                AssistantPhase.IDLE -> intArrayOf(Color.parseColor("#9378FF"), Color.parseColor("#3B82F6"), Color.parseColor("#0A0F24"))
            }

            corePaint.shader = RadialGradient(
                cx - baseRadius * 0.24f,
                cy - baseRadius * 0.24f,
                baseRadius.coerceAtLeast(1f),
                colors,
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, baseRadius, corePaint)

            ringPaint.color = when (snapshot.phase) {
                AssistantPhase.LISTENING -> Color.parseColor("#5CE1FF")
                AssistantPhase.TRANSCRIBING -> Color.parseColor("#A855F7")
                AssistantPhase.THINKING -> Color.parseColor("#B5A7FF")
                AssistantPhase.SPEAKING -> Color.parseColor("#5CE1FF")
                AssistantPhase.EXECUTING -> Color.parseColor("#5CE1FF")
                AssistantPhase.INTERRUPTED -> Color.parseColor("#FB7185")
                AssistantPhase.RECOVERING -> Color.parseColor("#38BDF8")
                AssistantPhase.WAITING -> Color.parseColor("#38BDF8")
                AssistantPhase.PAUSED -> Color.parseColor("#F59E0B")
                AssistantPhase.SUCCESS -> Color.parseColor("#34D399")
                AssistantPhase.ERROR -> Color.parseColor("#FF6B6B")
                AssistantPhase.SILENT -> Color.parseColor("#64748B")
                AssistantPhase.SLEEPING -> Color.parseColor("#6D5CE7")
                AssistantPhase.SHUTDOWN -> Color.parseColor("#475569")
                AssistantPhase.IDLE -> Color.parseColor("#5CE1FF")
            }

            when (snapshot.phase) {
                AssistantPhase.IDLE -> {
                    // Minimal Animated Microphone + subtle cyan pulse ring (NO 'A' letter or face)
                    canvas.drawCircle(cx, cy, baseRadius + 1.5f, ringPaint)
                    secondaryRingPaint.color = Color.parseColor("#665CE1FF")
                    val breatheR = baseRadius * (1.08f + 0.04f * sin(angleRad))
                    canvas.drawCircle(cx, cy, breatheR, secondaryRingPaint)
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius, alphaVal = 240)
                }

                AssistantPhase.LISTENING, AssistantPhase.INTERRUPTED -> {
                    // Minimal Animated Microphone + concentric acoustic waveform arcs
                    canvas.drawCircle(cx, cy, baseRadius + 2f, ringPaint)
                    val energy = if (snapshot.phase == AssistantPhase.INTERRUPTED) 0.35f else snapshot.micRmsNormalized
                    val rippleExpand = baseRadius * (1.08f + energy * 0.18f)
                    arcPaint.color = Color.parseColor("#995CE1FF")
                    arcPaint.strokeWidth = 2.8f
                    arcRect.set(cx - rippleExpand, cy - rippleExpand, cx + rippleExpand, cy + rippleExpand)
                    canvas.drawArc(arcRect, -38f, 76f, false, arcPaint)
                    canvas.drawArc(arcRect, 142f, 76f, false, arcPaint)
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius)
                }

                AssistantPhase.SPEAKING -> {
                    // Live vertical audio waveform bars + orbital glow ring
                    canvas.drawCircle(cx, cy, baseRadius + 2f, ringPaint)
                    canvas.save()
                    canvas.rotate(-18f, cx, cy)
                    secondaryRingPaint.color = Color.parseColor("#5CE1FF")
                    val rx = baseRadius * (1.16f + snapshot.speakingEnergy * 0.08f)
                    ovalRect.set(cx - rx, cy - baseRadius * 0.36f, cx + rx, cy + baseRadius * 0.36f)
                    canvas.drawOval(ovalRect, secondaryRingPaint)
                    canvas.restore()

                    glyphPaint.color = Color.WHITE
                    glyphPaint.alpha = 255
                    glyphPaint.strokeWidth = (baseRadius * 0.11f).coerceAtLeast(2.8f)
                    val offsets = floatArrayOf(-0.42f, -0.21f, 0f, 0.21f, 0.42f)
                    val weights = floatArrayOf(0.45f, 0.75f, 1.0f, 0.75f, 0.45f)
                    for (i in offsets.indices) {
                        val bx = cx + offsets[i] * baseRadius
                        val pulse = 0.55f + 0.45f * abs(sin(angleRad * 2f + i * 0.8f))
                        val halfH = baseRadius * (0.14f + snapshot.speakingEnergy * 0.34f) * weights[i] * pulse
                        canvas.drawLine(bx, cy - halfH, bx, cy + halfH, glyphPaint)
                    }
                }

                AssistantPhase.THINKING -> {
                    canvas.drawCircle(cx, cy, baseRadius + 4f, ringPaint)
                    for (i in 0 until 3) {
                        val theta = angleRad + (i * 2f * Math.PI.toFloat() / 3f)
                        val px = cx + (baseRadius + 5f) * cos(theta)
                        val py = cy + (baseRadius + 5f) * sin(theta)
                        canvas.drawCircle(px, py, 3.5f, particlePaint)
                    }
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius * 0.86f, alphaVal = 200)
                }

                AssistantPhase.EXECUTING, AssistantPhase.TRANSCRIBING, AssistantPhase.WAITING, AssistantPhase.RECOVERING -> {
                    arcPaint.color = when (snapshot.phase) {
                        AssistantPhase.TRANSCRIBING -> Color.parseColor("#C084FC")
                        AssistantPhase.RECOVERING -> Color.parseColor("#38BDF8")
                        else -> Color.parseColor("#5CE1FF")
                    }
                    arcPaint.strokeWidth = 4.5f
                    val r = baseRadius + 5f
                    arcRect.set(cx - r, cy - r, cx + r, cy + r)
                    canvas.drawArc(arcRect, phaseTick * 360f, 140f, false, arcPaint)
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius * 0.88f, alphaVal = 215)
                }

                AssistantPhase.PAUSED -> {
                    canvas.drawCircle(cx, cy, baseRadius + 3f, ringPaint)
                    glyphPaint.color = Color.WHITE
                    glyphPaint.alpha = 255
                    glyphPaint.strokeWidth = (baseRadius * 0.14f).coerceAtLeast(3.2f)
                    val barHalf = baseRadius * 0.28f
                    val barOffset = baseRadius * 0.20f
                    canvas.drawLine(cx - barOffset, cy - barHalf, cx - barOffset, cy + barHalf, glyphPaint)
                    canvas.drawLine(cx + barOffset, cy - barHalf, cx + barOffset, cy + barHalf, glyphPaint)
                }

                AssistantPhase.SUCCESS -> {
                    canvas.drawCircle(cx, cy, baseRadius + 4f, ringPaint)
                    glyphPaint.color = Color.WHITE
                    glyphPaint.alpha = 255
                    glyphPaint.strokeWidth = (baseRadius * 0.13f).coerceAtLeast(3f)
                    canvas.drawLine(cx - baseRadius * 0.28f, cy + baseRadius * 0.02f, cx - baseRadius * 0.05f, cy + baseRadius * 0.25f, glyphPaint)
                    canvas.drawLine(cx - baseRadius * 0.05f, cy + baseRadius * 0.25f, cx + baseRadius * 0.30f, cy - baseRadius * 0.20f, glyphPaint)
                }

                AssistantPhase.ERROR -> {
                    canvas.drawCircle(cx, cy, baseRadius + 4f, ringPaint)
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius * 0.86f, alphaVal = 180)
                }

                AssistantPhase.SILENT, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN -> {
                    canvas.drawCircle(cx, cy, baseRadius + 1.5f, ringPaint)
                    drawMinimalMicrophone(canvas, cx, cy, baseRadius * 0.85f, alphaVal = 140)
                }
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
