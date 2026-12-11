package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.action.ActionEngine
import com.example.ai.AIEngine
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.UniversalOptionalAiClient
import com.example.ai.WebSearchService
import com.example.data.firebase.FirebaseManager
import com.example.data.local.LocalDatabase
import com.example.data.repository.ConversationRepository
import com.example.data.repository.MemoryEngine
import com.example.data.repository.SettingsRepository
import com.example.location.LocationHelper
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionManager
import com.example.reminder.ReminderManager
import com.example.security.ApiKeyStore
import com.example.session.AssistantCoordinator
import com.example.session.AssistantSessionStateHolder
import com.example.system.ShizukuModule
import com.example.voice.VoiceEngine

class AYRAAIApplication : Application() {

    val localDatabase: LocalDatabase by lazy { LocalDatabase.getInstance(this) }
    val apiKeyStore: ApiKeyStore by lazy { ApiKeyStore(this) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val firebaseManager: FirebaseManager by lazy { FirebaseManager(this) }
    val sessionStateHolder: AssistantSessionStateHolder by lazy { AssistantSessionStateHolder() }
    val memoryEngine: MemoryEngine by lazy {
        MemoryEngine(
            memoryDao = localDatabase.memoryDao(),
            noteDao = localDatabase.noteDao(),
            reminderDao = localDatabase.reminderDao(),
            firebaseManager = firebaseManager
        )
    }
    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(
            chatDao = localDatabase.chatDao(),
            firebaseManager = firebaseManager
        )
    }
    val taskRecoveryRepository: com.example.data.repository.TaskRecoveryRepository by lazy {
        com.example.data.repository.TaskRecoveryRepository(
            checkpointDao = localDatabase.taskCheckpointDao(),
            timelineDao = localDatabase.actionTimelineDao(),
            firebaseManager = firebaseManager
        )
    }
    val actionEngine: ActionEngine by lazy { ActionEngine(this) }
    val geminiClient: GeminiClient by lazy { GeminiClient(apiKeyStore, this) }
    val groqClient: GroqClient by lazy { GroqClient(apiKeyStore, this) }
    val optionalAiClient: UniversalOptionalAiClient by lazy { UniversalOptionalAiClient(apiKeyStore, this) }
    val openAiCompatClient: com.example.ai.OpenAiCompatibleProviderClient by lazy {
        com.example.ai.OpenAiCompatibleProviderClient(apiKeyStore, this)
    }
    val multiAiProviderManager: com.example.ai.MultiAiProviderManager by lazy {
        com.example.ai.MultiAiProviderManager()
    }
    val aiEngine: AIEngine by lazy {
        AIEngine(
            geminiClient = geminiClient,
            groqClient = groqClient,
            optionalClient = optionalAiClient,
            openAiCompatClient = openAiCompatClient,
            providerManager = multiAiProviderManager
        )
    }
    val onDeviceOcrEngine: com.example.screen.OnDeviceOcrEngine by lazy {
        com.example.screen.OnDeviceOcrEngine()
    }
    val screenUnderstandingEngine: com.example.screen.ScreenUnderstandingEngine by lazy {
        com.example.screen.ScreenUnderstandingEngine(
            ocrEngine = onDeviceOcrEngine,
            aiEngine = aiEngine
        )
    }
    val webSearchService: WebSearchService by lazy { WebSearchService() }
    val liveInfoService: com.example.ai.LiveInfoService by lazy {
        com.example.ai.LiveInfoService(
            locationHelper = locationHelper,
            webSearchService = webSearchService
        )
    }
    val callControlManager: com.example.action.CallControlManager by lazy {
        com.example.action.CallControlManager(this)
    }
    val ambientWakeAudioEngine: com.example.voice.AmbientWakeAudioEngine by lazy {
        com.example.voice.AmbientWakeAudioEngine(this)
    }
    val voiceEngine: VoiceEngine by lazy { VoiceEngine(this, sessionStateHolder, apiKeyStore) }
    val reminderManager: ReminderManager by lazy { ReminderManager(this) }
    val permissionManager: PermissionManager by lazy { PermissionManager(this) }
    val shizukuModule: ShizukuModule by lazy { ShizukuModule(this) }
    val locationHelper: LocationHelper by lazy { LocationHelper(this) }
    val systemHealthMonitor: com.example.health.SystemHealthMonitor by lazy {
        com.example.health.SystemHealthMonitor(
            context = this,
            permissionManager = permissionManager,
            voiceEngine = voiceEngine,
            aiEngine = aiEngine,
            firebaseManager = firebaseManager,
            shizukuModule = shizukuModule
        )
    }
    val unifiedSettingsController: com.example.session.UnifiedSettingsController by lazy {
        com.example.session.UnifiedSettingsController(
            settingsRepo = settingsRepository,
            permissionManager = permissionManager,
            aiEngine = aiEngine
        )
    }

    val assistantCoordinator: AssistantCoordinator by lazy {
        AssistantCoordinator(
            appContext = this,
            apiKeyStore = apiKeyStore,
            settingsRepo = settingsRepository,
            firebaseManager = firebaseManager,
            memoryEngine = memoryEngine,
            conversationRepo = conversationRepository,
            taskRecoveryRepo = taskRecoveryRepository,
            actionEngine = actionEngine,
            aiEngine = aiEngine,
            screenUnderstandingEngine = screenUnderstandingEngine,
            webSearchService = webSearchService,
            liveInfoService = liveInfoService,
            callControlManager = callControlManager,
            ambientWakeAudioEngine = ambientWakeAudioEngine,
            unifiedSettingsController = unifiedSettingsController,
            voiceEngine = voiceEngine,
            reminderManager = reminderManager,
            permissionManager = permissionManager,
            locationHelper = locationHelper,
            sessionState = sessionStateHolder,
            systemHealthMonitor = systemHealthMonitor
        )
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return

            val orbChannel = NotificationChannel(
                FloatingOrbService.ORB_CHANNEL_ID,
                getString(R.string.orb_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.orb_notification_channel_desc)
                setShowBadge(false)
            }

            val reminderChannel = NotificationChannel(
                ReminderManager.REMINDER_CHANNEL_ID,
                getString(R.string.reminder_notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.reminder_notification_channel_desc)
            }

            nm.createNotificationChannel(orbChannel)
            nm.createNotificationChannel(reminderChannel)
        }
    }
}
