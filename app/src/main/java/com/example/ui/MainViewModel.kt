package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import com.example.AYRAAIApplication
import com.example.accessibility.ScreenEngine
import com.example.action.ActionOutcome
import com.example.action.CallControlCapabilities
import com.example.action.ContactMatch
import com.example.action.PendingSensitiveAction
import com.example.ai.AiProviderDiagnostics
import com.example.ai.OptionalAiProtocol
import com.example.ai.OptionalProviderPreset
import com.example.data.firebase.BackendStatus
import com.example.data.local.ActionTimelineEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.ResponseStyle
import com.example.health.SystemHealthReport
import com.example.notification.NotificationBridge
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionKind
import com.example.security.SharedAiProvider
import com.example.session.AssistantSessionSnapshot
import com.example.session.FileMetadataInfo
import com.example.session.MissingPermissionPrompt
import com.example.session.PendingAttachment
import com.example.session.VoiceCloneUiState
import com.example.data.repository.TtsProviderType
import com.example.session.PendingMediaRequest
import com.example.system.ShizukuDiagnosticsState
import com.example.voice.AmbientWakeState
import com.example.voice.AudioDiagnosticSnapshot
import com.example.voice.CartesiaStatus
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.ElevenLabsStatus
import com.example.voice.ElevenLabsSubscriptionInfo
import com.example.voice.ElevenLabsVoiceInfo
import com.example.voice.NativeFemaleTtsStatus
import com.example.voice.VoiceCloneClipState
import com.example.voice.VoiceMessageDraftState
import com.example.voice.VoiceOption
import com.example.voice.VoiceUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AYRAAIApplication
    private val coordinator = app.assistantCoordinator
    val permissionManager = app.permissionManager

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = coordinator.messages
    val totalMessageCount: StateFlow<Int> = coordinator.totalMessageCount
    val memories: StateFlow<List<MemoryEntity>> = coordinator.memories
    val notes: StateFlow<List<NoteEntity>> = coordinator.notes
    val reminders: StateFlow<List<ReminderEntity>> = coordinator.reminders
    val settings: StateFlow<AyraSettings> = coordinator.settings
    val backendStatus: StateFlow<BackendStatus> = coordinator.backendStatus
    val voiceState: StateFlow<VoiceUiState> = coordinator.voiceState
    val availableVoices: StateFlow<List<VoiceOption>> = coordinator.availableVoices
    val cartesiaStatus: StateFlow<CartesiaStatus> = coordinator.cartesiaStatus
    val cartesiaFemaleVoices: StateFlow<List<CartesiaVoiceInfo>> = coordinator.cartesiaFemaleVoices
    val elevenLabsStatus: StateFlow<ElevenLabsStatus> = coordinator.elevenLabsStatus
    val elevenLabsVoices: StateFlow<List<ElevenLabsVoiceInfo>> = coordinator.elevenLabsVoices
    val elevenLabsSubscription: StateFlow<ElevenLabsSubscriptionInfo> = coordinator.elevenLabsSubscription
    val audioDiagnostics: StateFlow<AudioDiagnosticSnapshot> = coordinator.audioDiagnostics
    val voiceCloneClipState: StateFlow<VoiceCloneClipState> = coordinator.voiceCloneClipState
    val voiceCloneUiState: StateFlow<VoiceCloneUiState> = coordinator.voiceCloneUiState
    val nativeFemaleStatus: StateFlow<NativeFemaleTtsStatus> = coordinator.nativeFemaleStatus
    val isScreenCaptureActive: StateFlow<Boolean> = coordinator.isScreenCaptureActive
    val screenCaptureStatusText: StateFlow<String> = coordinator.screenCaptureStatusText
    val sessionSnapshot: StateFlow<AssistantSessionSnapshot> = coordinator.sessionSnapshot
    val aiDiagnostics: StateFlow<AiProviderDiagnostics> = coordinator.aiDiagnostics
    val cartesiaDetectedModels: StateFlow<List<String>> = coordinator.cartesiaDetectedModels
    val geminiKeyMasked: StateFlow<String> = coordinator.geminiKeyMasked
    val groqKeyMasked: StateFlow<String> = coordinator.groqKeyMasked
    val openRouterKeyMasked: StateFlow<String> = coordinator.openRouterKeyMasked
    val openRouterBackupKeyMasked: StateFlow<String> = coordinator.openRouterBackupKeyMasked
    val aimlApiKeyMasked: StateFlow<String> = coordinator.aimlApiKeyMasked
    val openAiKeyMasked: StateFlow<String> = coordinator.openAiKeyMasked
    val zAiKeyMasked: StateFlow<String> = coordinator.zAiKeyMasked
    val optionalKeyMasked: StateFlow<String> = coordinator.optionalKeyMasked
    val cartesiaKeyMasked: StateFlow<String> = coordinator.cartesiaKeyMasked
    val elevenLabsKeyMasked: StateFlow<String> = coordinator.elevenLabsKeyMasked
    val apiGroupMaskedKeys: StateFlow<Map<Int, Map<SharedAiProvider, String>>> = coordinator.apiGroupMaskedKeys
    val ambientWakeState: StateFlow<AmbientWakeState> = coordinator.ambientWakeState
    val callCapabilities: StateFlow<CallControlCapabilities> = coordinator.callCapabilities
    val isOrbRunning: StateFlow<Boolean> = FloatingOrbService.isRunning
    val isScreenServiceConnected: StateFlow<Boolean> = ScreenEngine.isServiceEnabledInSystem
    val isNotifListenerConnected: StateFlow<Boolean> = NotificationBridge.isListenerConnected
    val isThinking: StateFlow<Boolean> = coordinator.isThinking
    val streamingText: StateFlow<String?> = coordinator.streamingText
    val pendingConfirmation: StateFlow<PendingSensitiveAction?> = coordinator.pendingConfirmation
    val pendingDisambiguation: StateFlow<ActionOutcome.NeedsDisambiguation?> = coordinator.pendingDisambiguation
    val missingPermissionPrompt: StateFlow<MissingPermissionPrompt?> = coordinator.missingPermissionPrompt
    val lastBrowserSearchUrl: StateFlow<String?> = coordinator.lastBrowserSearchUrl
    val pendingAttachment: StateFlow<PendingAttachment?> = coordinator.pendingAttachment
    val pendingMediaRequest: StateFlow<PendingMediaRequest?> = coordinator.pendingMediaRequest
    val lastPickedFileMeta: StateFlow<FileMetadataInfo?> = coordinator.lastPickedFileMeta
    val permissionItems: StateFlow<List<PermissionItemState>> = coordinator.permissionItems
    val toastBanner: StateFlow<String?> = coordinator.toastBanner
    val restorableCheckpoint: StateFlow<TaskCheckpointEntity?> = coordinator.restorableCheckpoint
    val actionTimelineEvents: StateFlow<List<ActionTimelineEntity>> = coordinator.actionTimelineEvents
    val voiceMessageDraftState: StateFlow<VoiceMessageDraftState> = coordinator.voiceMessageDraftState
    val systemHealthReport: StateFlow<SystemHealthReport?> = coordinator.systemHealthReport
    val shizukuStatus: StateFlow<ShizukuDiagnosticsState> = coordinator.shizukuStatus

    init {
        coordinator.initializeOnce()
    }

    fun refreshPermissions() = coordinator.refreshPermissions()
    fun runSystemHealthCheck(attemptRecovery: Boolean = false) = coordinator.runSystemHealthCheck(attemptRecovery)
    fun clearSystemDiagnostics() = coordinator.clearSystemDiagnostics()
    fun openBatteryOptimizationSettings() = coordinator.openBatteryOptimizationSettings()
    fun loadMoreMessages() = coordinator.loadMoreMessages()
    fun dismissToastBanner() = coordinator.dismissToastBanner()
    fun postBanner(msg: String) = coordinator.postBanner(msg)
    fun dismissBrowserUrlOffer() = coordinator.dismissBrowserUrlOffer()
    fun clearMissingPermissionPrompt() = coordinator.clearMissingPermissionPrompt()
    fun setCloudSyncEnabled(enabled: Boolean) = coordinator.setCloudSyncEnabled(enabled)
    fun reconnectBackend(customUrl: String? = null) = coordinator.reconnectBackend(customUrl)

    fun completeOnboardingWithName(name: String) = coordinator.completeOnboardingWithName(name)
    fun greetOnActivation() = coordinator.greetIfNewSession()
    fun startVoiceInput() = coordinator.startVoiceSession(greetIfFirstTurn = true, preferBackupAi = false)
    fun startPrimaryVoiceInput() = coordinator.startVoiceSession(greetIfFirstTurn = true, preferBackupAi = false)
    fun startBackupVoiceInput() = coordinator.startVoiceSession(greetIfFirstTurn = true, preferBackupAi = true)
    fun stopVoiceInput() = coordinator.stopVoiceInput()
    fun interruptSpeaking() = coordinator.interruptSpeaking()
    fun pauseVoiceSession() = coordinator.pauseVoiceSession()
    fun resumeFromPause() = coordinator.resumeFromPause()
    fun resumeRestoredCheckpoint() = coordinator.resumeRestoredCheckpoint()
    fun dismissRestoredCheckpoint() = coordinator.dismissRestoredCheckpoint()
    fun endAssistantSession() = coordinator.endAssistantSession()
    fun stopActiveAutomationTask() = coordinator.stopActiveAutomationTask()
    fun enterSleepMode() = coordinator.enterSleepMode()
    fun wakeUpFromSleepOrShutdown() = coordinator.wakeUpFromSleepOrShutdown()
    fun performGracefulFullShutdown() = coordinator.performGracefulFullShutdown()

    fun startVoiceMessageRecording() = coordinator.startVoiceMessageRecording()
    fun pauseVoiceMessageRecording() = coordinator.pauseVoiceMessageRecording()
    fun resumeVoiceMessageRecording() = coordinator.resumeVoiceMessageRecording()
    fun stopVoiceMessageRecording() = coordinator.stopVoiceMessageRecording()
    fun toggleVoiceMessagePreview() = coordinator.toggleVoiceMessagePreview()
    fun cancelVoiceMessageRecording() = coordinator.cancelVoiceMessageRecording()
    fun sendVoiceMessageDraft() = coordinator.sendVoiceMessageDraft()

    fun verifyCartesiaConnection() = coordinator.verifyCartesiaConnection()
    fun previewFemaleVoice() = coordinator.previewFemaleVoice()
    fun previewSpecificCartesiaVoice(voiceId: String, isCustom: Boolean = true) =
        coordinator.previewSpecificCartesiaVoice(voiceId, isCustom)

    fun selectCartesiaFemaleVoice(voice: CartesiaVoiceInfo) = coordinator.selectCartesiaFemaleVoice(voice)
    fun startVoiceCloneRecording() = coordinator.startVoiceCloneRecording()
    fun stopVoiceCloneRecording() = coordinator.stopVoiceCloneRecording()
    fun toggleVoiceCloneClipPreview() = coordinator.toggleVoiceCloneClipPreview()
    fun importVoiceCloneAudioUri(uri: Uri) = coordinator.importVoiceCloneAudioUri(uri)
    fun cancelVoiceCloneFlow() = coordinator.cancelVoiceCloneFlow()
    fun createVoiceCloneFromPreparedClip(voiceName: String) = coordinator.createVoiceCloneFromPreparedClip(voiceName)
    fun verifyPrivateVoiceId(voiceId: String) = coordinator.verifyPrivateVoiceId(voiceId)
    fun saveAndUseCustomVoice(voice: CartesiaVoiceInfo, activateNow: Boolean = true) =
        coordinator.saveAndUseCustomVoice(voice, activateNow)

    fun resetToDefaultFemaleVoice() = coordinator.resetToDefaultFemaleVoice()

    fun startMediaProjectionCapture(resultCode: Int, data: Intent) =
        coordinator.startMediaProjectionCapture(resultCode, data)

    fun stopMediaProjectionCapture() = coordinator.stopMediaProjectionCapture()
    fun triggerQuickScreenRead() = coordinator.triggerQuickScreenRead()

    fun updateVoiceSpeed(speed: Float) = coordinator.updateVoiceSpeed(speed)
    fun openDeveloperWhatsApp() = coordinator.openDeveloperWhatsApp()

    fun attachImageUri(uri: Uri) = coordinator.attachImageUri(uri)
    fun attachDocumentUri(uri: Uri) = coordinator.attachDocumentUri(uri)
    fun clearAttachment() = coordinator.clearAttachment()
    fun clearPendingMediaRequest() = coordinator.clearPendingMediaRequest()
    fun onPickedMediaFromGallery(uri: Uri, isVideo: Boolean, query: String = "") =
        coordinator.onPickedMediaFromGallery(uri, isVideo, query)
    fun deleteLastPickedFile() = coordinator.requestDeleteLastPickedFile()
    fun onSystemMediaDeleteCompleted(deleted: Boolean, displayName: String) =
        coordinator.onSystemMediaDeleteCompleted(deleted, displayName)
    fun sendMessage(rawInput: String) = coordinator.sendMessage(rawInput)

    fun selectDisambiguatedContact(contact: ContactMatch) = coordinator.selectDisambiguatedContact(contact)
    fun dismissDisambiguation() = coordinator.dismissDisambiguation()
    fun confirmPendingAction() = coordinator.confirmPendingAction()
    fun cancelPendingAction() = coordinator.cancelPendingAction()

    fun saveNote(title: String, content: String, existingId: String? = null) =
        coordinator.saveNote(title, content, existingId)

    fun deleteNote(id: String) = coordinator.deleteNote(id)
    fun addReminderFromUi(title: String, notes: String, triggerAtMillis: Long) =
        coordinator.addReminderFromUi(title, notes, triggerAtMillis)

    fun toggleReminderComplete(reminder: ReminderEntity) = coordinator.toggleReminderComplete(reminder)
    fun cancelReminder(reminder: ReminderEntity) = coordinator.cancelReminder(reminder)
    fun deleteReminder(reminder: ReminderEntity) = coordinator.deleteReminder(reminder)

    fun addManualMemory(content: String, category: String) = coordinator.addManualMemory(content, category)
    fun deleteMemory(id: String) = coordinator.deleteMemory(id)
    fun clearConversationHistory() = coordinator.clearConversationHistory()
    fun clearAllMemories() = coordinator.clearAllMemories()
    fun clearActionHistoryAndDiagnostics() = coordinator.clearActionHistoryAndDiagnostics()
    fun clearFeedbackLearningData() = coordinator.clearFeedbackLearningData()

    fun setFloatingOrbEnabled(enabled: Boolean): Boolean {
        coordinator.scopeSetFloatingOrb(enabled)
        if (enabled) {
            FloatingOrbService.start(app)
            if (!permissionManager.isOverlayGranted()) {
                coordinator.postBanner(
                    "AYRA কথা বলুন নোটিফিকেশন চালু হয়েছে। ভাসমান অর্ভ দেখাতে 'অনুমতি' ট্যাব থেকে ফ্লোটিং অর্ভ ওভারলে চালু করুন।"
                )
            }
        } else {
            FloatingOrbService.stop(app)
        }
        return true
    }

    fun setScreenAssistanceEnabled(enabled: Boolean) = coordinator.setScreenAssistanceEnabled(enabled)
    fun setNotificationAccessEnabled(enabled: Boolean) = coordinator.setNotificationAccessEnabled(enabled)

    fun testFirebaseBackend() = coordinator.testFirebaseBackend()
    fun connectGeminiApi(rawKey: String) = coordinator.connectGeminiApi(rawKey)
    fun reconnectGeminiApi() = coordinator.reconnectGeminiApi()
    fun disconnectGeminiApi() = coordinator.disconnectGeminiApi()
    fun refreshGeminiModels() = coordinator.refreshGeminiModels()
    fun selectGeminiModel(modelId: String) = coordinator.selectGeminiModel(modelId)

    fun connectGroqApi(rawKey: String) = coordinator.connectGroqApi(rawKey)
    fun reconnectGroqApi() = coordinator.reconnectGroqApi()
    fun disconnectGroqApi() = coordinator.disconnectGroqApi()
    fun refreshGroqModels() = coordinator.refreshGroqModels()

    fun connectOptionalAiApi(
        rawKey: String,
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        manualModelId: String
    ) = coordinator.connectOptionalAiApi(rawKey, preset, providerName, baseUrl, protocol, manualModelId)

    fun reconnectOptionalAiApi(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        manualModelId: String
    ) = coordinator.reconnectOptionalAiApi(preset, providerName, baseUrl, protocol, manualModelId)

    fun disconnectOptionalAiApi() = coordinator.disconnectOptionalAiApi()
    fun refreshOptionalModels() = coordinator.refreshOptionalModels()
    fun updateOptionalEnabled(enabled: Boolean) = coordinator.updateOptionalEnabled(enabled)
    fun selectOptionalModel(modelId: String) = coordinator.selectOptionalModel(modelId)
    fun updateOptionalConfigDraft(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol
    ) = coordinator.updateOptionalConfigDraft(preset, providerName, baseUrl, protocol)
    fun testOptionalConnection() = coordinator.testOptionalConnection()

    fun connectCartesiaApi(rawKey: String) = coordinator.connectCartesiaApi(rawKey)
    fun reconnectCartesiaApi() = coordinator.reconnectCartesiaApi()
    fun disconnectCartesiaApi() = coordinator.disconnectCartesiaApi()
    fun selectCartesiaTtsModel(modelId: String) = coordinator.selectCartesiaTtsModel(modelId)

    fun connectElevenLabsApi(rawKey: String) = coordinator.connectElevenLabsApi(rawKey)
    fun reconnectElevenLabsApi() = coordinator.reconnectElevenLabsApi()
    fun disconnectElevenLabsApi() = coordinator.disconnectElevenLabsApi()
    fun selectElevenLabsVoice(voice: ElevenLabsVoiceInfo) = coordinator.selectElevenLabsVoice(voice)
    fun previewElevenLabsVoice(voiceId: String? = null) = coordinator.previewElevenLabsVoice(voiceId)
    fun updateTtsProviderType(provider: TtsProviderType) = coordinator.updateTtsProviderType(provider)
    fun updateOpenRouterModelSlots(primary: String, secondary: String, backup: String) =
        coordinator.updateOpenRouterModelSlots(primary, secondary, backup)
    fun updateOpenRouterPaidSwitchApproved(approved: Boolean) =
        coordinator.updateOpenRouterPaidSwitchApproved(approved)

    fun updatePrimaryAiProvider(provider: AiProviderType) = coordinator.updatePrimaryAiProvider(provider)
    fun updateFallbackAiProvider(provider: AiProviderType?) = coordinator.updateFallbackAiProvider(provider)
    fun updateGeminiEnabled(enabled: Boolean) = coordinator.updateGeminiEnabled(enabled)
    fun updateGroqEnabled(enabled: Boolean) = coordinator.updateGroqEnabled(enabled)
    fun updateGroqModelId(modelId: String) = coordinator.updateGroqModelId(modelId)
    fun testGeminiConnection() = coordinator.testGeminiConnection()
    fun testGroqConnection() = coordinator.testGroqConnection()
    fun updateAiRoutingMode(mode: AiRoutingMode) = coordinator.updateAiRoutingMode(mode)
    fun moveManualPriority(provider: AiProviderType, moveUp: Boolean) =
        coordinator.moveManualPriority(provider, moveUp)
    fun updateDedicatedProviderEnabled(provider: AiProviderType, enabled: Boolean) =
        coordinator.updateDedicatedProviderEnabled(provider, enabled)
    fun saveDedicatedProviderApiKeyOnly(provider: AiProviderType, rawKey: String) =
        coordinator.saveDedicatedProviderApiKeyOnly(provider, rawKey)
    fun connectDedicatedProviderApi(provider: AiProviderType, rawKey: String) =
        coordinator.connectDedicatedProviderApi(provider, rawKey)
    fun testDedicatedProviderConnection(provider: AiProviderType) =
        coordinator.testDedicatedProviderConnection(provider)
    fun refreshDedicatedProviderModels(provider: AiProviderType) =
        coordinator.refreshDedicatedProviderModels(provider)
    fun selectDedicatedProviderModel(provider: AiProviderType, modelId: String) =
        coordinator.selectDedicatedProviderModel(provider, modelId)
    fun disconnectDedicatedProviderApi(provider: AiProviderType) =
        coordinator.disconnectDedicatedProviderApi(provider)
    fun updateBackupOpenRouterEnabled(enabled: Boolean) =
        coordinator.updateBackupOpenRouterEnabled(enabled)
    fun updateBackupOpenRouterPaidSwitchApproved(approved: Boolean) =
        coordinator.updateBackupOpenRouterPaidSwitchApproved(approved)
    fun saveBackupOpenRouterKeyOnly(rawKey: String) =
        coordinator.saveBackupOpenRouterKeyOnly(rawKey)
    fun connectBackupOpenRouterApi(rawKey: String) =
        coordinator.connectBackupOpenRouterApi(rawKey)
    fun testBackupOpenRouterConnection() =
        coordinator.testBackupOpenRouterConnection()
    fun refreshBackupOpenRouterModels() =
        coordinator.refreshBackupOpenRouterModels()
    fun selectBackupOpenRouterModel(modelId: String, paidApproved: Boolean = false) {
        if (paidApproved) {
            coordinator.updateBackupOpenRouterPaidSwitchApproved(true)
        }
        coordinator.selectBackupOpenRouterModel(modelId)
    }
    fun disconnectBackupOpenRouterApi() =
        coordinator.disconnectBackupOpenRouterApi()

    fun addApiKeyGroup() = coordinator.addApiKeyGroup()
    fun activateApiKeyGroup(groupId: Int) = coordinator.activateApiKeyGroup(groupId)
    fun updateGroupProviderEnabled(groupId: Int, provider: SharedAiProvider, enabled: Boolean) =
        coordinator.updateGroupProviderEnabled(groupId, provider, enabled)
    fun saveGroupProviderKeyOnly(groupId: Int, provider: SharedAiProvider, rawKey: String) =
        coordinator.saveGroupProviderKeyOnly(groupId, provider, rawKey)
    fun connectGroupProviderApi(groupId: Int, provider: SharedAiProvider, rawKey: String) =
        coordinator.connectGroupProviderApi(groupId, provider, rawKey)
    fun testGroupProviderConnection(groupId: Int, provider: SharedAiProvider) =
        coordinator.testGroupProviderConnection(groupId, provider)
    fun refreshGroupProviderModels(groupId: Int, provider: SharedAiProvider) =
        coordinator.refreshGroupProviderModels(groupId, provider)
    fun selectGroupProviderModel(groupId: Int, provider: SharedAiProvider, modelId: String, paidApproved: Boolean = false) =
        coordinator.selectGroupProviderModel(groupId, provider, modelId, paidApproved)
    fun updateGroupOpenRouterPaidSwitchApproved(groupId: Int, approved: Boolean) =
        coordinator.updateGroupOpenRouterPaidSwitchApproved(groupId, approved)
    fun disconnectGroupProviderApi(groupId: Int, provider: SharedAiProvider) =
        coordinator.disconnectGroupProviderApi(groupId, provider)
    fun updateScreenVisionCloudConsent(granted: Boolean) = coordinator.updateScreenVisionCloudConsent(granted)
    fun updateShizukuModuleEnabled(enabled: Boolean) = coordinator.updateShizukuModuleEnabled(enabled)
    fun openShizukuApp() = coordinator.openShizukuApp()
    fun updateSilentModeEnabled(enabled: Boolean) = coordinator.updateSilentModeEnabled(enabled)
    fun updateProactiveScreenAwareness(enabled: Boolean) = coordinator.updateProactiveScreenAwareness(enabled)
    fun updateAmbientListeningEnabled(enabled: Boolean) = coordinator.updateAmbientListeningEnabled(enabled)
    fun updateHeyAyraWakeWordEnabled(enabled: Boolean) = coordinator.updateHeyAyraWakeWordEnabled(enabled)
    fun updateLowEndModeOption(option: LowEndModeOption) = coordinator.updateLowEndModeOption(option)
    fun updateInterruptPolicy(policy: InterruptPolicy) = coordinator.updateInterruptPolicy(policy)
    fun updateResponseStyle(style: ResponseStyle) = coordinator.updateResponseStyle(style)
    fun updateAutoSpeak(enabled: Boolean) = coordinator.updateAutoSpeak(enabled)
    fun updatePreferredName(name: String) = coordinator.updatePreferredName(name)
    fun updatePreferredVoice(voiceName: String) = coordinator.updatePreferredVoice(voiceName)
    fun updateGreetingEnabled(enabled: Boolean) = coordinator.updateGreetingEnabled(enabled)
    fun updateTrustedWhatsAppSend(enabled: Boolean) = coordinator.updateTrustedWhatsAppSend(enabled)
    fun updateSearchConfig(endpoint: String, apiKey: String, engineId: String) =
        coordinator.updateSearchConfig(endpoint, apiKey, engineId)

    fun openPermissionSettings(kind: PermissionKind) = coordinator.openPermissionSettings(kind)
    fun openBrowserUrl(url: String) = coordinator.openBrowserUrl(url)

    override fun onCleared() {
        if (!FloatingOrbService.isRunning.value && !coordinator.isCrossAppOrbHandoffActive()) {
            coordinator.stopVoiceInput()
        }
        super.onCleared()
    }
}
