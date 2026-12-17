package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.firebase.RtdbConnectionState
import com.example.health.SystemHealthReport
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionKind
import com.example.security.SharedAiProvider
import com.example.ui.MainViewModel
import com.example.ui.screens.ApiKeyGroupsScreen
import com.example.ui.screens.AyraSplashOverlay
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.ProductivityScreen
import com.example.ui.screens.SettingsBackendScreen
import com.example.ui.screens.TextCommandScreen
import com.example.ui.screens.VoiceHomeScreen
import com.example.ui.screens.WelcomeSetupScreen
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraDeepBlack
import com.example.ui.theme.AyraGraphite
import com.example.ui.theme.AyraGraphiteBright
import com.example.ui.theme.AyraTextPrimary
import com.example.ui.theme.AyraTextSecondary
import com.example.ui.theme.AyraTheme

object AyraRoutes {
    const val VOICE = "voice"
    const val TEXT = "text"
    const val TASKS = "tasks"
    const val PERMISSIONS = "permissions"
    const val SETTINGS = "settings"
    const val API_KEY_SETTINGS = "api_key_settings"
}

data class NavTabItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

val ayraNavTabs = listOf(
    NavTabItem(AyraRoutes.VOICE, "ভয়েস", Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
    NavTabItem(AyraRoutes.TEXT, "লিখে বলুন", Icons.Filled.EditNote, Icons.Outlined.EditNote),
    NavTabItem(AyraRoutes.PERMISSIONS, "অনুমতি", Icons.Filled.Security, Icons.Outlined.Security),
    NavTabItem(AyraRoutes.SETTINGS, "সেটিং", Icons.Filled.Settings, Icons.Outlined.Settings)
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()

        val startListeningFromLaunch = isVoiceLaunchIntent(intent)

        setContent {
            AyraTheme {
                AyraRootApp(
                    viewModel = viewModel,
                    startListeningOnLaunch = startListeningFromLaunch
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isVoiceLaunchIntent(intent)) {
            if (viewModel.settings.value.onboardingCompleted) {
                val preferBackup = intent.getBooleanExtra(FloatingOrbService.EXTRA_PREFER_BACKUP_AI, false)
                if (preferBackup) viewModel.startBackupVoiceInput() else viewModel.startPrimaryVoiceInput()
            }
        } else if (viewModel.settings.value.onboardingCompleted) {
            viewModel.greetOnActivation()
        }
    }

    override fun onDestroy() {
        if (!isChangingConfigurations && !FloatingOrbService.isRunning.value) {
            val app = application as? AYRAAIApplication
            val st = viewModel.settings.value
            if (!st.floatingOrbEnabled) {
                app?.assistantCoordinator?.voiceEngine?.stopListening()
                app?.assistantCoordinator?.voiceEngine?.stopSpeaking()
            }
        }
        super.onDestroy()
    }

    private fun isVoiceLaunchIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.action == ACTION_START_VOICE_SESSION ||
            intent.getBooleanExtra(FloatingOrbService.EXTRA_START_LISTENING, false)
    }

    companion object {
        const val ACTION_START_VOICE_SESSION = "com.example.ACTION_START_VOICE_SESSION"
    }
}

@Composable
private fun AyraRootApp(
    viewModel: MainViewModel,
    startListeningOnLaunch: Boolean
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AyraRoutes.VOICE

    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val totalMessageCount by viewModel.totalMessageCount.collectAsStateWithLifecycle()
    val streamingText by viewModel.streamingText.collectAsStateWithLifecycle()
    val sessionSnapshot by viewModel.sessionSnapshot.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val availableVoices by viewModel.availableVoices.collectAsStateWithLifecycle()
    val cartesiaStatus by viewModel.cartesiaStatus.collectAsStateWithLifecycle()
    val cartesiaFemaleVoices by viewModel.cartesiaFemaleVoices.collectAsStateWithLifecycle()
    val voiceCloneClipState by viewModel.voiceCloneClipState.collectAsStateWithLifecycle()
    val voiceCloneUiState by viewModel.voiceCloneUiState.collectAsStateWithLifecycle()
    val nativeFemaleStatus by viewModel.nativeFemaleStatus.collectAsStateWithLifecycle()
    val isScreenCaptureActive by viewModel.isScreenCaptureActive.collectAsStateWithLifecycle()
    val screenCaptureStatusText by viewModel.screenCaptureStatusText.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val backendStatus by viewModel.backendStatus.collectAsStateWithLifecycle()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsStateWithLifecycle()
    val pendingDisambiguation by viewModel.pendingDisambiguation.collectAsStateWithLifecycle()
    val missingPermissionPrompt by viewModel.missingPermissionPrompt.collectAsStateWithLifecycle()
    val pendingAttachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()
    val browserSearchUrl by viewModel.lastBrowserSearchUrl.collectAsStateWithLifecycle()
    val aiDiagnostics by viewModel.aiDiagnostics.collectAsStateWithLifecycle()
    val cartesiaDetectedModels by viewModel.cartesiaDetectedModels.collectAsStateWithLifecycle()
    val geminiKeyMasked by viewModel.geminiKeyMasked.collectAsStateWithLifecycle()
    val groqKeyMasked by viewModel.groqKeyMasked.collectAsStateWithLifecycle()
    val openRouterKeyMasked by viewModel.openRouterKeyMasked.collectAsStateWithLifecycle()
    val openRouterBackupKeyMasked by viewModel.openRouterBackupKeyMasked.collectAsStateWithLifecycle()
    val aimlApiKeyMasked by viewModel.aimlApiKeyMasked.collectAsStateWithLifecycle()
    val openAiKeyMasked by viewModel.openAiKeyMasked.collectAsStateWithLifecycle()
    val zAiKeyMasked by viewModel.zAiKeyMasked.collectAsStateWithLifecycle()
    val optionalKeyMasked by viewModel.optionalKeyMasked.collectAsStateWithLifecycle()
    val cartesiaKeyMasked by viewModel.cartesiaKeyMasked.collectAsStateWithLifecycle()
    val elevenLabsStatus by viewModel.elevenLabsStatus.collectAsStateWithLifecycle()
    val elevenLabsVoices by viewModel.elevenLabsVoices.collectAsStateWithLifecycle()
    val elevenLabsSubscription by viewModel.elevenLabsSubscription.collectAsStateWithLifecycle()
    val elevenLabsKeyMasked by viewModel.elevenLabsKeyMasked.collectAsStateWithLifecycle()
    val apiGroupMaskedKeys by viewModel.apiGroupMaskedKeys.collectAsStateWithLifecycle()
    val audioDiagnostics by viewModel.audioDiagnostics.collectAsStateWithLifecycle()
    val pendingMediaRequest by viewModel.pendingMediaRequest.collectAsStateWithLifecycle()
    val lastPickedFileMeta by viewModel.lastPickedFileMeta.collectAsStateWithLifecycle()
    val ambientWakeState by viewModel.ambientWakeState.collectAsStateWithLifecycle()
    val callCapabilities by viewModel.callCapabilities.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val permissions by viewModel.permissionItems.collectAsStateWithLifecycle()
    val isOrbRunning by viewModel.isOrbRunning.collectAsStateWithLifecycle()
    val toastBanner by viewModel.toastBanner.collectAsStateWithLifecycle()
    val systemHealthReport by viewModel.systemHealthReport.collectAsStateWithLifecycle()
    val restorableCheckpoint by viewModel.restorableCheckpoint.collectAsStateWithLifecycle()
    val actionTimelineEvents by viewModel.actionTimelineEvents.collectAsStateWithLifecycle()
    val voiceMessageDraftState by viewModel.voiceMessageDraftState.collectAsStateWithLifecycle()
    val shizukuStatus by viewModel.shizukuStatus.collectAsStateWithLifecycle()

    var activeMediaIsVideo by remember { mutableStateOf(false) }
    var activeMediaQuery by remember { mutableStateOf("") }
    var activeDeleteDisplayName by remember { mutableStateOf("") }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onPickedMediaFromGallery(uri, isVideo = activeMediaIsVideo, query = activeMediaQuery)
        } else {
            viewModel.postBanner("গ্যালারি থেকে কোনো ছবি বা ভিডিও নির্বাচন করা হয়নি।")
        }
    }

    val mediaDeleteSenderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onSystemMediaDeleteCompleted(
            deleted = result.resultCode == Activity.RESULT_OK,
            displayName = activeDeleteDisplayName
        )
    }

    LaunchedEffect(pendingMediaRequest) {
        val req = pendingMediaRequest ?: return@LaunchedEffect
        viewModel.clearPendingMediaRequest()
        when (req) {
            is com.example.session.PendingMediaRequest.PickPhoto -> {
                activeMediaIsVideo = false
                activeMediaQuery = req.query
                runCatching {
                    galleryPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }.onFailure {
                    viewModel.postBanner("ফটো পিকার চালু করা যায়নি।")
                }
            }
            is com.example.session.PendingMediaRequest.PickVideo -> {
                activeMediaIsVideo = true
                activeMediaQuery = req.query
                runCatching {
                    galleryPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                }.onFailure {
                    viewModel.postBanner("ভিডিও পিকার চালু করা যায়নি।")
                }
            }
            is com.example.session.PendingMediaRequest.RequestSystemDelete -> {
                activeDeleteDisplayName = req.displayName
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        val pendingIntent = MediaStore.createDeleteRequest(
                            context.contentResolver,
                            listOf(req.uri)
                        )
                        mediaDeleteSenderLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        )
                    }.onFailure {
                        viewModel.onSystemMediaDeleteCompleted(deleted = false, displayName = req.displayName)
                    }
                } else {
                    val deletedCount = runCatching {
                        context.contentResolver.delete(req.uri, null, null)
                    }.getOrDefault(0)
                    viewModel.onSystemMediaDeleteCompleted(
                        deleted = deletedCount > 0,
                        displayName = req.displayName
                    )
                }
            }
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startMediaProjectionCapture(result.resultCode, data)
        } else {
            viewModel.postBanner("স্ক্রিন ক্যাপচার অনুমতি বাতিল করা হয়েছে।")
        }
        viewModel.refreshPermissions()
    }

    fun requestMediaProjectionPermission() {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm != null) {
            screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            viewModel.postBanner("এই ডিভাইসে MediaProjection পাওয়া যায়নি।")
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var onboardingJustFinished by rememberSaveable { mutableStateOf(false) }
    var showSplash by rememberSaveable { mutableStateOf(!startListeningOnLaunch) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(startListeningOnLaunch, settings.onboardingCompleted, showSplash) {
        if (!settings.onboardingCompleted || showSplash) return@LaunchedEffect
        if (onboardingJustFinished) {
            onboardingJustFinished = false
            return@LaunchedEffect
        }
        if (startListeningOnLaunch) {
            viewModel.startVoiceInput()
        } else {
            viewModel.greetOnActivation()
        }
    }

    LaunchedEffect(sessionSnapshot.isSessionActive, sessionSnapshot.phase, isOrbRunning) {
        if (isOrbRunning) {
            FloatingOrbService.syncSession(context)
        }
    }

    LaunchedEffect(toastBanner) {
        toastBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissToastBanner()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (!settings.onboardingCompleted) {
            Scaffold(
                containerColor = AyraDeepBlack,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing
            ) { innerPadding ->
                WelcomeSetupScreen(
                    initialName = settings.userPreferredName,
                    permissions = permissions,
                    isOnline = backendStatus.isInternetAvailable,
                    onRefreshPermissions = viewModel::refreshPermissions,
                    onCompleteOnboarding = { chosenName ->
                        onboardingJustFinished = true
                        viewModel.completeOnboardingWithName(chosenName)
                    },
                    modifier = Modifier.padding(innerPadding)
                )
            }
        } else {
            MainAuthenticatedShell(
                context = context,
                navController = navController,
                currentRoute = currentRoute,
                snackbarHostState = snackbarHostState,
                viewModel = viewModel,
                messages = messages,
                totalMessageCount = totalMessageCount,
                streamingText = streamingText,
                sessionSnapshot = sessionSnapshot,
                voiceState = voiceState,
                availableVoices = availableVoices,
                cartesiaStatus = cartesiaStatus,
                cartesiaFemaleVoices = cartesiaFemaleVoices,
                voiceCloneClipState = voiceCloneClipState,
                voiceCloneUiState = voiceCloneUiState,
                nativeFemaleStatus = nativeFemaleStatus,
                isScreenCaptureActive = isScreenCaptureActive,
                screenCaptureStatusText = screenCaptureStatusText,
                settings = settings,
                backendStatus = backendStatus,
                pendingConfirmation = pendingConfirmation,
                pendingDisambiguation = pendingDisambiguation,
                missingPermissionPrompt = missingPermissionPrompt,
                pendingAttachment = pendingAttachment,
                browserSearchUrl = browserSearchUrl,
                aiDiagnostics = aiDiagnostics,
                cartesiaDetectedModels = cartesiaDetectedModels,
                geminiKeyMasked = geminiKeyMasked,
                groqKeyMasked = groqKeyMasked,
                openRouterKeyMasked = openRouterKeyMasked,
                openRouterBackupKeyMasked = openRouterBackupKeyMasked,
                aimlApiKeyMasked = aimlApiKeyMasked,
                openAiKeyMasked = openAiKeyMasked,
                zAiKeyMasked = zAiKeyMasked,
                optionalKeyMasked = optionalKeyMasked,
                cartesiaKeyMasked = cartesiaKeyMasked,
                elevenLabsStatus = elevenLabsStatus,
                elevenLabsVoices = elevenLabsVoices,
                elevenLabsSubscription = elevenLabsSubscription,
                elevenLabsKeyMasked = elevenLabsKeyMasked,
                apiGroupMaskedKeys = apiGroupMaskedKeys,
                audioDiagnostics = audioDiagnostics,
                lastPickedFileMeta = lastPickedFileMeta,
                ambientWakeState = ambientWakeState,
                callCapabilities = callCapabilities,
                notes = notes,
                reminders = reminders,
                memories = memories,
                permissions = permissions,
                systemHealthReport = systemHealthReport,
                restorableCheckpoint = restorableCheckpoint,
                actionTimelineEvents = actionTimelineEvents,
                voiceMessageDraftState = voiceMessageDraftState,
                shizukuStatus = shizukuStatus,
                onRequestMediaProjectionPermission = ::requestMediaProjectionPermission
            )
        }

        AyraSplashOverlay(
            visible = showSplash,
            lowEndModeOption = settings.lowEndModeOption,
            onFinished = { showSplash = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainAuthenticatedShell(
    context: Context,
    navController: androidx.navigation.NavHostController,
    currentRoute: String,
    snackbarHostState: SnackbarHostState,
    viewModel: MainViewModel,
    messages: List<com.example.data.local.ChatMessageEntity>,
    totalMessageCount: Int,
    streamingText: String?,
    sessionSnapshot: com.example.session.AssistantSessionSnapshot,
    voiceState: com.example.voice.VoiceUiState,
    availableVoices: List<com.example.voice.VoiceOption>,
    cartesiaStatus: com.example.voice.CartesiaStatus,
    cartesiaFemaleVoices: List<com.example.voice.CartesiaVoiceInfo>,
    voiceCloneClipState: com.example.voice.VoiceCloneClipState,
    voiceCloneUiState: com.example.session.VoiceCloneUiState,
    nativeFemaleStatus: com.example.voice.NativeFemaleTtsStatus,
    isScreenCaptureActive: Boolean,
    screenCaptureStatusText: String,
    settings: com.example.data.repository.AyraSettings,
    backendStatus: com.example.data.firebase.BackendStatus,
    pendingConfirmation: com.example.action.PendingSensitiveAction?,
    pendingDisambiguation: com.example.action.ActionOutcome.NeedsDisambiguation?,
    missingPermissionPrompt: com.example.session.MissingPermissionPrompt?,
    pendingAttachment: com.example.session.PendingAttachment?,
    browserSearchUrl: String?,
    aiDiagnostics: com.example.ai.AiProviderDiagnostics,
    cartesiaDetectedModels: List<String>,
    geminiKeyMasked: String,
    groqKeyMasked: String,
    openRouterKeyMasked: String,
    openRouterBackupKeyMasked: String,
    aimlApiKeyMasked: String,
    openAiKeyMasked: String,
    zAiKeyMasked: String,
    optionalKeyMasked: String,
    cartesiaKeyMasked: String,
    elevenLabsStatus: com.example.voice.ElevenLabsStatus,
    elevenLabsVoices: List<com.example.voice.ElevenLabsVoiceInfo>,
    elevenLabsSubscription: com.example.voice.ElevenLabsSubscriptionInfo,
    elevenLabsKeyMasked: String,
    apiGroupMaskedKeys: Map<Int, Map<SharedAiProvider, String>>,
    audioDiagnostics: com.example.voice.AudioDiagnosticSnapshot,
    lastPickedFileMeta: com.example.session.FileMetadataInfo?,
    ambientWakeState: com.example.voice.AmbientWakeState,
    callCapabilities: com.example.action.CallControlCapabilities,
    notes: List<com.example.data.local.NoteEntity>,
    reminders: List<com.example.data.local.ReminderEntity>,
    memories: List<com.example.data.local.MemoryEntity>,
    permissions: List<com.example.permissions.PermissionItemState>,
    systemHealthReport: SystemHealthReport?,
    restorableCheckpoint: com.example.data.local.TaskCheckpointEntity?,
    actionTimelineEvents: List<com.example.data.local.ActionTimelineEntity>,
    voiceMessageDraftState: com.example.voice.VoiceMessageDraftState,
    shizukuStatus: com.example.system.ShizukuDiagnosticsState,
    onRequestMediaProjectionPermission: () -> Unit
) {

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val hasPostNotif = permissions.find { it.id == "notifications" }?.isGranted ?: true
    val hasMicPermission = permissions.find { it.id == "mic" }?.isGranted ?: false
    val latestAssistantMessage = remember(messages) {
        messages.lastOrNull { it.role == "assistant" }
    }
    val isImeVisible = WindowInsets.isImeVisible

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            containerColor = AyraDeepBlack,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing.exclude(WindowInsets.ime),
            bottomBar = {
                if (!useRail && !(isImeVisible && currentRoute == AyraRoutes.TEXT)) {
                    NavigationBar(containerColor = AyraGraphite) {
                        ayraNavTabs.forEach { tab ->
                            val selected = currentRoute == tab.route ||
                                (tab.route == AyraRoutes.SETTINGS && currentRoute == AyraRoutes.API_KEY_SETTINGS)
                            val iconScale by animateFloatAsState(
                                targetValue = if (selected) 1.12f else 1.0f,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                label = "nav_scale_${tab.route}"
                            )
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                        modifier = Modifier
                                            .size(24.dp)
                                            .scale(iconScale)
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AyraCyanHighlight,
                                    selectedTextColor = AyraTextPrimary,
                                    indicatorColor = AyraGraphiteBright,
                                    unselectedIconColor = AyraTextSecondary,
                                    unselectedTextColor = AyraTextSecondary
                                ),
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = AyraGraphite) {
                        ayraNavTabs.forEach { tab ->
                            val selected = currentRoute == tab.route ||
                                (tab.route == AyraRoutes.SETTINGS && currentRoute == AyraRoutes.API_KEY_SETTINGS)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(24.dp)
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = AyraCyanHighlight,
                                    selectedTextColor = AyraTextPrimary,
                                    indicatorColor = AyraGraphiteBright,
                                    unselectedIconColor = AyraTextSecondary,
                                    unselectedTextColor = AyraTextSecondary
                                ),
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AyraRoutes.VOICE,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(AyraRoutes.VOICE) {
                        VoiceHomeScreen(
                            settings = settings,
                            sessionSnapshot = sessionSnapshot,
                            voiceState = voiceState,
                            latestAssistantMessage = latestAssistantMessage,
                            isOnline = backendStatus.isInternetAvailable,
                            hasMicPermission = hasMicPermission,
                            pendingConfirmation = pendingConfirmation,
                            pendingDisambiguation = pendingDisambiguation,
                            missingPermissionPrompt = missingPermissionPrompt,
                            browserSearchUrl = browserSearchUrl,
                            aiDiagnostics = aiDiagnostics,
                            ambientWakeState = ambientWakeState,
                            restorableCheckpoint = restorableCheckpoint,
                            onStartVoice = viewModel::startVoiceInput,
                            onStartPrimaryVoice = viewModel::startPrimaryVoiceInput,
                            onStartBackupVoice = viewModel::startBackupVoiceInput,
                            onStopVoice = viewModel::stopVoiceInput,
                            onInterruptSpeaking = viewModel::interruptSpeaking,
                            onEndSession = viewModel::endAssistantSession,
                            onStopActiveTask = { viewModel.stopActiveAutomationTask() },
                            onPauseSession = viewModel::pauseVoiceSession,
                            onResumeFromPause = viewModel::resumeFromPause,
                            onResumeCheckpoint = viewModel::resumeRestoredCheckpoint,
                            onDismissCheckpoint = viewModel::dismissRestoredCheckpoint,
                            onWakeUp = viewModel::wakeUpFromSleepOrShutdown,
                            onRefreshPermissions = viewModel::refreshPermissions,
                            onConfirmAction = viewModel::confirmPendingAction,
                            onCancelAction = viewModel::cancelPendingAction,
                            onSelectDisambiguatedContact = viewModel::selectDisambiguatedContact,
                            onDismissDisambiguation = viewModel::dismissDisambiguation,
                            onDismissPermissionPrompt = viewModel::clearMissingPermissionPrompt,
                            onOpenBrowserUrl = viewModel::openBrowserUrl,
                            onDismissBrowserOffer = viewModel::dismissBrowserUrlOffer,
                            onRequestAccessibilityPermission = {
                                viewModel.openPermissionSettings(PermissionKind.ACCESSIBILITY_SETTINGS)
                            },
                            onRequestScreenCapturePermission = { onRequestMediaProjectionPermission() },
                            onRequestOverlayPermission = {
                                viewModel.openPermissionSettings(PermissionKind.OVERLAY_SETTINGS)
                            }
                        )
                    }
                    composable(AyraRoutes.TEXT) {
                        TextCommandScreen(
                            messages = messages,
                            totalMessageCount = totalMessageCount,
                            streamingText = streamingText,
                            sessionSnapshot = sessionSnapshot,
                            isOnline = backendStatus.isInternetAvailable,
                            pendingConfirmation = pendingConfirmation,
                            pendingDisambiguation = pendingDisambiguation,
                            missingPermissionPrompt = missingPermissionPrompt,
                            pendingAttachment = pendingAttachment,
                            browserSearchUrl = browserSearchUrl,
                            hasMicPermission = hasMicPermission,
                            voiceMessageDraftState = voiceMessageDraftState,
                            actionTimelineEvents = actionTimelineEvents,
                            onSendMessage = viewModel::sendMessage,
                            onClearConversation = viewModel::clearConversationHistory,
                            onLoadMore = viewModel::loadMoreMessages,
                            onConfirmAction = viewModel::confirmPendingAction,
                            onCancelAction = viewModel::cancelPendingAction,
                            onSelectDisambiguatedContact = viewModel::selectDisambiguatedContact,
                            onDismissDisambiguation = viewModel::dismissDisambiguation,
                            onDismissPermissionPrompt = viewModel::clearMissingPermissionPrompt,
                            onAttachImage = viewModel::attachImageUri,
                            onAttachDocument = viewModel::attachDocumentUri,
                            onClearAttachment = viewModel::clearAttachment,
                            onOpenBrowserUrl = viewModel::openBrowserUrl,
                            onDismissBrowserOffer = viewModel::dismissBrowserUrlOffer,
                            onRequestAccessibilityPermission = {
                                viewModel.openPermissionSettings(PermissionKind.ACCESSIBILITY_SETTINGS)
                            },
                            onRequestScreenCapturePermission = { onRequestMediaProjectionPermission() },
                            onRequestOverlayPermission = {
                                viewModel.openPermissionSettings(PermissionKind.OVERLAY_SETTINGS)
                            },
                            onStartVoiceMessage = viewModel::startVoiceMessageRecording,
                            onPauseVoiceMessage = viewModel::pauseVoiceMessageRecording,
                            onResumeVoiceMessage = viewModel::resumeVoiceMessageRecording,
                            onStopVoiceMessage = viewModel::stopVoiceMessageRecording,
                            onToggleVoiceMessagePreview = viewModel::toggleVoiceMessagePreview,
                            onCancelVoiceMessage = viewModel::cancelVoiceMessageRecording,
                            onSendVoiceMessage = viewModel::sendVoiceMessageDraft,
                            onRefreshPermissions = viewModel::refreshPermissions
                        )
                    }
                    composable(AyraRoutes.TASKS) {
                        ProductivityScreen(
                            notes = notes,
                            reminders = reminders,
                            memories = memories,
                            hasPostNotificationsPermission = hasPostNotif,
                            isCloudSyncConnected = backendStatus.rtdbState is RtdbConnectionState.Connected,
                            onSaveNote = viewModel::saveNote,
                            onDeleteNote = viewModel::deleteNote,
                            onAddReminder = viewModel::addReminderFromUi,
                            onToggleReminderComplete = viewModel::toggleReminderComplete,
                            onCancelReminder = viewModel::cancelReminder,
                            onDeleteReminder = viewModel::deleteReminder,
                            onAddMemory = viewModel::addManualMemory,
                            onDeleteMemory = viewModel::deleteMemory
                        )
                    }
                    composable(AyraRoutes.PERMISSIONS) {
                        PermissionsScreen(
                            permissions = permissions,
                            onOpenSettings = viewModel::openPermissionSettings,
                            onRequestScreenCapture = { onRequestMediaProjectionPermission() },
                            onStopScreenCapture = viewModel::stopMediaProjectionCapture,
                            onRefreshStatuses = viewModel::refreshPermissions,
                            onOpenBatteryOptimization = viewModel::openBatteryOptimizationSettings,
                            lastPickedFileMeta = lastPickedFileMeta,
                            onPickedGalleryMedia = { uri, isVideo ->
                                viewModel.onPickedMediaFromGallery(uri, isVideo = isVideo, query = "")
                            },
                            onAttachDocument = viewModel::attachDocumentUri,
                            onDeleteLastPickedFile = viewModel::deleteLastPickedFile,
                            shizukuState = shizukuStatus,
                            onOpenShizukuApp = viewModel::openShizukuApp
                        )
                    }
                    composable(AyraRoutes.SETTINGS) {
                        SettingsBackendScreen(
                            settings = settings,
                            backendStatus = backendStatus,
                            cartesiaStatus = cartesiaStatus,
                            cartesiaFemaleVoices = cartesiaFemaleVoices,
                            cartesiaDetectedModels = cartesiaDetectedModels,
                            voiceCloneClipState = voiceCloneClipState,
                            voiceCloneUiState = voiceCloneUiState,
                            nativeFemaleStatus = nativeFemaleStatus,
                            availableFemaleBackupVoices = availableVoices,
                            isScreenCaptureActive = isScreenCaptureActive,
                            screenCaptureStatusText = screenCaptureStatusText,
                            aiDiagnostics = aiDiagnostics,
                            geminiKeyMasked = geminiKeyMasked,
                            groqKeyMasked = groqKeyMasked,
                            openRouterKeyMasked = openRouterKeyMasked,
                            aimlApiKeyMasked = aimlApiKeyMasked,
                            openAiKeyMasked = openAiKeyMasked,
                            zAiKeyMasked = zAiKeyMasked,
                            optionalKeyMasked = optionalKeyMasked,
                            cartesiaKeyMasked = cartesiaKeyMasked,
                            elevenLabsStatus = elevenLabsStatus,
                            elevenLabsVoices = elevenLabsVoices,
                            elevenLabsSubscription = elevenLabsSubscription,
                            elevenLabsKeyMasked = elevenLabsKeyMasked,
                            audioDiagnostics = audioDiagnostics,
                            ambientWakeState = ambientWakeState,
                            callCapabilities = callCapabilities,
                            onUpdatePreferredName = viewModel::updatePreferredName,
                            onUpdateAutoSpeak = viewModel::updateAutoSpeak,
                            onUpdateGreetingEnabled = viewModel::updateGreetingEnabled,
                            onUpdateFloatingOrb = { enabled -> viewModel.setFloatingOrbEnabled(enabled) },
                            onUpdatePreferredBackupVoice = viewModel::updatePreferredVoice,
                            onSelectCartesiaVoice = viewModel::selectCartesiaFemaleVoice,
                            onSelectCartesiaTtsModel = viewModel::selectCartesiaTtsModel,
                            onUpdateVoiceSpeed = viewModel::updateVoiceSpeed,
                            onVerifyCartesia = viewModel::verifyCartesiaConnection,
                            onPreviewFemaleVoice = viewModel::previewFemaleVoice,
                            onPreviewSpecificCartesiaVoice = viewModel::previewSpecificCartesiaVoice,
                            onStartCloneRecording = viewModel::startVoiceCloneRecording,
                            onStopCloneRecording = viewModel::stopVoiceCloneRecording,
                            onToggleCloneClipPreview = viewModel::toggleVoiceCloneClipPreview,
                            onImportCloneAudioUri = viewModel::importVoiceCloneAudioUri,
                            onCreateVoiceClone = viewModel::createVoiceCloneFromPreparedClip,
                            onCancelCloneFlow = viewModel::cancelVoiceCloneFlow,
                            onVerifyPrivateVoiceId = viewModel::verifyPrivateVoiceId,
                            onSaveAndUseCustomVoice = viewModel::saveAndUseCustomVoice,
                            onResetToDefaultVoice = viewModel::resetToDefaultFemaleVoice,
                            onStartScreenCapture = { onRequestMediaProjectionPermission() },
                            onStopScreenCapture = viewModel::stopMediaProjectionCapture,
                            onUpdateTrustedWhatsAppSend = viewModel::updateTrustedWhatsAppSend,
                            onSetCloudSyncEnabled = viewModel::setCloudSyncEnabled,
                            onTestFirebaseBackend = viewModel::testFirebaseBackend,
                            onConnectGeminiApi = viewModel::connectGeminiApi,
                            onReconnectGeminiApi = viewModel::reconnectGeminiApi,
                            onDisconnectGeminiApi = viewModel::disconnectGeminiApi,
                            onRefreshGeminiModels = viewModel::refreshGeminiModels,
                            onSelectGeminiModel = viewModel::selectGeminiModel,
                            onConnectGroqApi = viewModel::connectGroqApi,
                            onReconnectGroqApi = viewModel::reconnectGroqApi,
                            onDisconnectGroqApi = viewModel::disconnectGroqApi,
                            onRefreshGroqModels = viewModel::refreshGroqModels,
                            onConnectOptionalAiApi = viewModel::connectOptionalAiApi,
                            onReconnectOptionalAiApi = viewModel::reconnectOptionalAiApi,
                            onDisconnectOptionalAiApi = viewModel::disconnectOptionalAiApi,
                            onRefreshOptionalModels = viewModel::refreshOptionalModels,
                            onUpdateOptionalEnabled = viewModel::updateOptionalEnabled,
                            onSelectOptionalModel = viewModel::selectOptionalModel,
                            onUpdateOptionalConfigDraft = viewModel::updateOptionalConfigDraft,
                            onTestOptionalConnection = viewModel::testOptionalConnection,
                            onConnectCartesiaApi = viewModel::connectCartesiaApi,
                            onReconnectCartesiaApi = viewModel::reconnectCartesiaApi,
                            onDisconnectCartesiaApi = viewModel::disconnectCartesiaApi,
                            onConnectElevenLabsApi = viewModel::connectElevenLabsApi,
                            onReconnectElevenLabsApi = viewModel::reconnectElevenLabsApi,
                            onDisconnectElevenLabsApi = viewModel::disconnectElevenLabsApi,
                            onSelectElevenLabsVoice = viewModel::selectElevenLabsVoice,
                            onPreviewElevenLabsVoice = viewModel::previewElevenLabsVoice,
                            onUpdateTtsProviderType = viewModel::updateTtsProviderType,
                            onUpdateOpenRouterModelSlots = viewModel::updateOpenRouterModelSlots,
                            onUpdateOpenRouterPaidSwitchApproved = viewModel::updateOpenRouterPaidSwitchApproved,
                            onUpdatePrimaryAiProvider = viewModel::updatePrimaryAiProvider,
                            onUpdateFallbackAiProvider = viewModel::updateFallbackAiProvider,
                            onUpdateGeminiEnabled = viewModel::updateGeminiEnabled,
                            onUpdateGroqEnabled = viewModel::updateGroqEnabled,
                            onUpdateGroqModelId = viewModel::updateGroqModelId,
                            onTestGeminiConnection = viewModel::testGeminiConnection,
                            onTestGroqConnection = viewModel::testGroqConnection,
                            onUpdateAiRoutingMode = viewModel::updateAiRoutingMode,
                            onMoveManualPriority = viewModel::moveManualPriority,
                            onUpdateDedicatedProviderEnabled = viewModel::updateDedicatedProviderEnabled,
                            onSaveDedicatedProviderKeyOnly = viewModel::saveDedicatedProviderApiKeyOnly,
                            onConnectDedicatedProviderApi = viewModel::connectDedicatedProviderApi,
                            onTestDedicatedProviderConnection = viewModel::testDedicatedProviderConnection,
                            onRefreshDedicatedProviderModels = viewModel::refreshDedicatedProviderModels,
                            onSelectDedicatedProviderModel = viewModel::selectDedicatedProviderModel,
                            onDisconnectDedicatedProviderApi = viewModel::disconnectDedicatedProviderApi,
                            onUpdateSilentMode = viewModel::updateSilentModeEnabled,
                            onUpdateProactiveScreenAwareness = viewModel::updateProactiveScreenAwareness,
                            onUpdateAmbientListening = viewModel::updateAmbientListeningEnabled,
                            onUpdateHeyAyraWakeWord = viewModel::updateHeyAyraWakeWordEnabled,
                            onUpdateLowEndMode = viewModel::updateLowEndModeOption,
                            onUpdateInterruptPolicy = viewModel::updateInterruptPolicy,
                            onEnterSleepMode = viewModel::enterSleepMode,
                            onPerformFullShutdown = viewModel::performGracefulFullShutdown,
                            onContactDeveloperWhatsApp = viewModel::openDeveloperWhatsApp,
                            systemHealthReport = systemHealthReport,
                            onRunSystemHealthCheck = viewModel::runSystemHealthCheck,
                            onClearSystemDiagnostics = viewModel::clearSystemDiagnostics,
                            backupOpenRouterKeyMasked = openRouterBackupKeyMasked,
                            onUpdateBackupOpenRouterEnabled = viewModel::updateBackupOpenRouterEnabled,
                            onSaveBackupOpenRouterKeyOnly = viewModel::saveBackupOpenRouterKeyOnly,
                            onConnectBackupOpenRouterApi = viewModel::connectBackupOpenRouterApi,
                            onTestBackupOpenRouterConnection = viewModel::testBackupOpenRouterConnection,
                            onRefreshBackupOpenRouterModels = viewModel::refreshBackupOpenRouterModels,
                            onSelectBackupOpenRouterModel = viewModel::selectBackupOpenRouterModel,
                            onDisconnectBackupOpenRouterApi = viewModel::disconnectBackupOpenRouterApi,
                            onOpenProductivity = { navigateToTab(AyraRoutes.TASKS) },
                            onOpenApiKeySettings = { navController.navigate(AyraRoutes.API_KEY_SETTINGS) },
                            onUpdateScreenVisionCloudConsent = viewModel::updateScreenVisionCloudConsent,
                            onUpdateShizukuModuleEnabled = viewModel::updateShizukuModuleEnabled,
                            onClearConversationHistory = viewModel::clearConversationHistory,
                            onClearAllMemories = viewModel::clearAllMemories,
                            onClearFeedbackLearning = viewModel::clearFeedbackLearningData,
                            onClearActionHistory = viewModel::clearActionHistoryAndDiagnostics
                        )
                    }
                    composable(AyraRoutes.API_KEY_SETTINGS) {
                        ApiKeyGroupsScreen(
                            settings = settings,
                            aiDiagnostics = aiDiagnostics,
                            groupMaskedKeys = apiGroupMaskedKeys,
                            onClose = { navController.popBackStack() },
                            onAddApiGroup = viewModel::addApiKeyGroup,
                            onActivateApiGroup = viewModel::activateApiKeyGroup,
                            onToggleGroupProviderEnabled = viewModel::updateGroupProviderEnabled,
                            onSaveGroupProviderKeyOnly = viewModel::saveGroupProviderKeyOnly,
                            onConnectGroupProviderApi = viewModel::connectGroupProviderApi,
                            onTestGroupProviderConnection = viewModel::testGroupProviderConnection,
                            onRefreshGroupProviderModels = viewModel::refreshGroupProviderModels,
                            onSelectGroupProviderModel = viewModel::selectGroupProviderModel,
                            onUpdateGroupOpenRouterPaidSwitchApproved = viewModel::updateGroupOpenRouterPaidSwitchApproved,
                            onDisconnectGroupProviderApi = viewModel::disconnectGroupProviderApi,
                            onUpdateAiRoutingMode = viewModel::updateAiRoutingMode
                        )
                    }
                }
            }
        }
    }
}
