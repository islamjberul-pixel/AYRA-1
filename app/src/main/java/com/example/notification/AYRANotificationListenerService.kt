package com.example.notification

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class AYRANotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationBridge.attachService(this)
    }

    override fun onListenerDisconnected() {
        NotificationBridge.detachService()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        NotificationBridge.detachService()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Privacy-by-design: never store notifications passively or expose OTP/password/banking alerts.
        if (sbn == null || sbn.packageName == packageName || sbn.isOngoing) return
        if (!NotificationBridge.isUserAccessEnabled.value) return

        val extras = sbn.notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        if (rawTitle.isBlank() && rawText.isBlank()) return
        if (NotificationBridge.isSensitiveContent(rawTitle, rawText)) return

        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(sbn.packageName)

        NotificationBridge.emitIncomingIfSafe(
            NotificationItem(
                packageName = sbn.packageName,
                appLabel = appLabel,
                title = if (rawTitle.isBlank()) appLabel else rawTitle,
                text = rawText,
                postTime = sbn.postTime,
                redactedForPrivacy = false
            )
        )
    }

    fun collectActiveNotifications(): List<NotificationItem> {
        val list = runCatching { activeNotifications }.getOrNull() ?: return emptyList()
        val pm = packageManager
        return list
            .filter { it.packageName != packageName && !it.isOngoing }
            .sortedByDescending { it.postTime }
            .take(15)
            .map { sbn ->
                val extras = sbn.notification.extras
                val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
                    ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()

                val appLabel = runCatching {
                    val ai = pm.getApplicationInfo(sbn.packageName, 0)
                    pm.getApplicationLabel(ai).toString()
                }.getOrDefault(sbn.packageName)

                val sensitive = NotificationBridge.isSensitiveContent(rawTitle, rawText)
                NotificationItem(
                    packageName = sbn.packageName,
                    appLabel = appLabel,
                    title = if (rawTitle.isBlank()) appLabel else rawTitle,
                    text = if (sensitive) "[Sensitive verification/password content redacted]" else rawText,
                    postTime = sbn.postTime,
                    redactedForPrivacy = sensitive
                )
            }
    }
}
