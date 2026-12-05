package com.example.notification

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class NotificationItem(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val redactedForPrivacy: Boolean
)

sealed interface NotificationReadResult {
    data class Success(val items: List<NotificationItem>) : NotificationReadResult
    data class Unavailable(val reason: String) : NotificationReadResult
}

object NotificationBridge {
    private val _isListenerConnected = MutableStateFlow(false)
    val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

    private val _isUserAccessEnabled = MutableStateFlow(false)
    val isUserAccessEnabled: StateFlow<Boolean> = _isUserAccessEnabled.asStateFlow()

    private val _incomingNotifications = MutableSharedFlow<NotificationItem>(extraBufferCapacity = 12)
    val incomingNotifications: SharedFlow<NotificationItem> = _incomingNotifications.asSharedFlow()

    @Volatile
    private var serviceRef: AYRANotificationListenerService? = null

    internal fun emitIncomingIfSafe(item: NotificationItem) {
        if (!_isUserAccessEnabled.value) return
        if (item.redactedForPrivacy || isSensitiveContent(item.title, item.text)) return
        _incomingNotifications.tryEmit(item)
    }

    private val sensitivePattern = Regex(
        "\\b(otp|one[- ]time|verification code|passcode|password|pin code|cvv|2fa|auth code)\\b",
        RegexOption.IGNORE_CASE
    )

    internal fun attachService(service: AYRANotificationListenerService) {
        serviceRef = service
        _isListenerConnected.value = true
    }

    internal fun detachService() {
        serviceRef = null
        _isListenerConnected.value = false
    }

    fun setUserAccessEnabled(enabled: Boolean) {
        _isUserAccessEnabled.value = enabled
    }

    fun isSensitiveContent(title: String, body: String): Boolean {
        return sensitivePattern.containsMatchIn("$title $body")
    }

    fun readCurrentNotifications(): NotificationReadResult {
        if (!_isUserAccessEnabled.value) {
            return NotificationReadResult.Unavailable(
                "AYRA AI-তে নোটিফিকেশন পড়া বন্ধ রয়েছে। অনুমতি ট্যাব থেকে নোটিফিকেশন অ্যাক্সেস চালু করো।"
            )
        }
        val service = serviceRef
            ?: return NotificationReadResult.Unavailable(
                "অ্যান্ড্রয়েড সেটিংসে AYRA AI নোটিফিকেশন অ্যাক্সেস চালু নেই।"
            )
        return NotificationReadResult.Success(service.collectActiveNotifications())
    }
}
