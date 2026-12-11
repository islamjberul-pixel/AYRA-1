package com.example.accessibility

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ScreenUiRole {
    BUTTON,
    MENU,
    FIELD,
    ERROR,
    TEXT
}

data class ScreenUiElement(
    val text: String,
    val role: ScreenUiRole,
    val description: String = "",
    val topPx: Int = 0,
    val leftPx: Int = 0
)

data class ScreenSnapshot(
    val packageName: String,
    val visibleTexts: List<String>,
    val clickableItems: List<String>,
    val editableFieldCount: Int,
    val capturedAt: Long = System.currentTimeMillis(),
    val appLabel: String = "",
    val menuOrNavItems: List<String> = emptyList(),
    val editableFieldLabels: List<String> = emptyList(),
    val detectedErrors: List<String> = emptyList(),
    val hasScrollableContent: Boolean = false,
    val redactedSensitiveCount: Int = 0,
    val orderedElements: List<ScreenUiElement> = emptyList()
)

sealed interface ScreenReadResult {
    data class Success(val snapshot: ScreenSnapshot) : ScreenReadResult
    data class Unavailable(val reason: String) : ScreenReadResult
}

sealed interface ScreenActionResult {
    data class Success(val message: String) : ScreenActionResult
    data class Failed(
        val reason: String,
        val ambiguousCandidates: List<String> = emptyList()
    ) : ScreenActionResult
}

data class ScreenChangeSignal(
    val packageName: String,
    val eventType: Int,
    val changedAtMs: Long = System.currentTimeMillis()
)

object ScreenEngine {
    private val _isServiceEnabledInSystem = MutableStateFlow(false)
    val isServiceEnabledInSystem: StateFlow<Boolean> = _isServiceEnabledInSystem.asStateFlow()

    private val _isUserAssistanceEnabled = MutableStateFlow(false)
    val isUserAssistanceEnabled: StateFlow<Boolean> = _isUserAssistanceEnabled.asStateFlow()

    private val _lastSnapshot = MutableStateFlow<ScreenSnapshot?>(null)
    val lastSnapshot: StateFlow<ScreenSnapshot?> = _lastSnapshot.asStateFlow()

    private val _screenChangeEvents = MutableSharedFlow<ScreenChangeSignal>(extraBufferCapacity = 8)
    val screenChangeEvents: SharedFlow<ScreenChangeSignal> = _screenChangeEvents.asSharedFlow()

    @Volatile
    private var serviceRef: AYRAAccessibilityService? = null

    internal fun emitScreenChangeSignal(packageName: String, eventType: Int) {
        if (!_isUserAssistanceEnabled.value) return
        _screenChangeEvents.tryEmit(
            ScreenChangeSignal(packageName = packageName, eventType = eventType)
        )
    }

    internal fun attachService(service: AYRAAccessibilityService) {
        serviceRef = service
        _isServiceEnabledInSystem.value = true
    }

    internal fun detachService() {
        serviceRef = null
        _isServiceEnabledInSystem.value = false
    }

    fun setUserAssistanceEnabled(enabled: Boolean) {
        _isUserAssistanceEnabled.value = enabled
        if (!enabled) {
            _lastSnapshot.value = null
        }
    }

    fun currentForegroundPackage(): String? {
        if (!_isUserAssistanceEnabled.value) return null
        return serviceRef?.currentForegroundPackageName()
    }

    fun readCurrentScreen(): ScreenReadResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenReadResult.Unavailable(
                "AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে। অনুমতি ট্যাব থেকে অ্যাক্সেসিবিলিটি চালু করো।"
            )
        }
        val service = serviceRef
            ?: return ScreenReadResult.Unavailable(
                "অ্যান্ড্রয়েড সেটিংসে AYRA AI অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।"
            )

        val result = service.captureAccessibleScreenSnapshot()
        if (result is ScreenReadResult.Success) {
            _lastSnapshot.value = result.snapshot
        }
        return result
    }

    fun clickElementByText(targetText: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.clickNodeMatching(targetText)
    }

    fun scrollScreen(forward: Boolean): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.scrollActiveWindow(forward)
    }

    fun typeText(text: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.typeIntoEditableNode(text)
    }

    fun navigateBack(): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return if (service.performBackNavigation()) {
            ScreenActionResult.Success("আগের স্ক্রিনে ফিরে যাওয়া হয়েছে।")
        } else {
            ScreenActionResult.Failed("বর্তমান স্ক্রিনে পেছনে যাওয়া সম্ভব হয়নি।")
        }
    }

    fun inspectWhatsAppScreen(expectedRecipient: String = ""): WhatsAppUiCheck {
        if (!_isUserAssistanceEnabled.value) {
            return WhatsAppUiCheck(
                isWhatsAppForeground = false,
                headerMatched = false,
                detectedHeader = "",
                composerText = "",
                hasSendButton = false,
                detail = "স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।"
            )
        }
        val service = serviceRef
            ?: return WhatsAppUiCheck(
                isWhatsAppForeground = false,
                headerMatched = false,
                detectedHeader = "",
                composerText = "",
                hasSendButton = false,
                detail = "অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।"
            )
        return service.inspectWhatsAppChatWindow(expectedRecipient)
    }

    fun searchAndOpenWhatsAppConversation(targetName: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.automateWhatsAppSearchAndOpen(targetName)
    }

    fun sendPreparedWhatsAppMessage(expectedRecipient: String, messageBody: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.verifyAndSendWhatsAppMessage(expectedRecipient, messageBody)
    }

    fun tapWhatsAppVoiceCall(): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.triggerWhatsAppVoiceCallButton()
    }

    fun searchInYouTube(query: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.automateYouTubeSearch(query)
    }

    fun clickResultByOrdinal(
        ordinalIndex: Int,
        fallbackKeywords: List<String> = emptyList()
    ): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.clickResultByOrdinal(ordinalIndex, fallbackKeywords)
    }

    fun inspectYouTubePlayerActive(): Boolean {
        if (!_isUserAssistanceEnabled.value) return false
        return serviceRef?.inspectYouTubeVideoPlayer() == true
    }

    fun searchInTikTok(query: String): ScreenActionResult {
        if (!_isUserAssistanceEnabled.value) {
            return ScreenActionResult.Failed("AYRA AI-তে স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ আছে।")
        }
        val service = serviceRef
            ?: return ScreenActionResult.Failed("অ্যান্ড্রয়েড সেটিংসে অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।")
        return service.automateTikTokSearch(query)
    }

    suspend fun waitForPackageForeground(
        expectedPackages: Set<String>,
        timeoutMs: Long = 2200L,
        pollIntervalMs: Long = 90L
    ): Boolean {
        if (!_isUserAssistanceEnabled.value || serviceRef == null) return false
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(150L)
        while (System.currentTimeMillis() < deadline) {
            val fg = currentForegroundPackage().orEmpty()
            if (fg in expectedPackages) return true
            delay(pollIntervalMs)
        }
        return currentForegroundPackage().orEmpty() in expectedPackages
    }

    suspend fun waitForCondition(
        timeoutMs: Long = 2000L,
        pollIntervalMs: Long = 100L,
        predicate: () -> Boolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(100L)
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            delay(pollIntervalMs)
        }
        return predicate()
    }
}

data class WhatsAppUiCheck(
    val isWhatsAppForeground: Boolean,
    val headerMatched: Boolean,
    val detectedHeader: String,
    val composerText: String,
    val hasSendButton: Boolean,
    val detail: String
)
