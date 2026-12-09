package com.example.permissions

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.accessibility.AYRAAccessibilityService
import com.example.accessibility.ScreenEngine
import com.example.screen.ScreenCaptureManager

enum class PermissionKind {
    RUNTIME,
    OVERLAY_SETTINGS,
    ACCESSIBILITY_SETTINGS,
    SCREEN_CAPTURE_CONSENT,
    NOTIFICATION_LISTENER_SETTINGS,
    EXACT_ALARM_SETTINGS,
    BATTERY_OPTIMIZATION_SETTINGS,
    APP_DETAILS_SETTINGS,
    PHOTO_PICKER_INFO
}

enum class PermissionStatusBadge(val label: String) {
    GRANTED("অনুমোদিত"),
    NOT_GRANTED("অনুমতি নেই"),
    RESTRICTED("সিস্টেম সীমাবদ্ধ"),
    UNSUPPORTED("সমর্থিত নয়"),
    NEEDS_USER_ACTION("ব্যবহারকারীর পদক্ষেপ প্রয়োজন")
}

data class PermissionItemState(
    val id: String,
    val title: String,
    val reason: String,
    val isGranted: Boolean,
    val isRequiredForCore: Boolean,
    val kind: PermissionKind,
    val manifestPermission: String? = null,
    val statusBadge: PermissionStatusBadge = if (isGranted) {
        PermissionStatusBadge.GRANTED
    } else {
        PermissionStatusBadge.NOT_GRANTED
    },
    val supportNote: String = ""
)

class PermissionManager(private val context: Context) {

    fun isRuntimeGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun isOverlayGranted(): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun isAccessibilityEnabled(): Boolean {
        if (ScreenEngine.isServiceEnabledInSystem.value) return true
        val expectedComponent = ComponentName(context, AYRAAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabledServices.split(':').any { it.equals(expectedComponent, ignoreCase = true) }
    }

    fun isNotificationListenerEnabled(): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
    }

    fun isExactAlarmGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    fun isBatteryOptimizationIgnored(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun collectAllStatuses(): List<PermissionItemState> {
        val micGranted = isRuntimeGranted(Manifest.permission.RECORD_AUDIO)
        val batteryIgnored = isBatteryOptimizationIgnored()
        val answerCallsSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val answerCallsGranted = answerCallsSupported && isRuntimeGranted(Manifest.permission.ANSWER_PHONE_CALLS)
        val notifPostGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isRuntimeGranted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        return listOf(
            PermissionItemState(
                id = "mic",
                title = "মাইক্রোফোন",
                reason = "আপনার ভয়েস কমান্ড ও অ্যাম্বিয়েন্ট/ওয়েক ওয়ার্ড শুনতে প্রয়োজন।",
                isGranted = micGranted,
                isRequiredForCore = true,
                kind = PermissionKind.RUNTIME,
                manifestPermission = Manifest.permission.RECORD_AUDIO,
                statusBadge = if (micGranted) PermissionStatusBadge.GRANTED else PermissionStatusBadge.NOT_GRANTED
            ),
            PermissionItemState(
                id = "contacts",
                title = "কন্টাক্টস",
                reason = "কল, SMS বা হোয়াটসঅ্যাপের জন্য নম্বর খুঁজতে প্রয়োজন।",
                isGranted = isRuntimeGranted(Manifest.permission.READ_CONTACTS),
                isRequiredForCore = false,
                kind = PermissionKind.RUNTIME,
                manifestPermission = Manifest.permission.READ_CONTACTS
            ),
            PermissionItemState(
                id = "call_phone",
                title = "ফোন কল",
                reason = "সরাসরি ফোন কল করতে প্রয়োজন; না দিলে ডায়ালার খুলবে।",
                isGranted = isRuntimeGranted(Manifest.permission.CALL_PHONE),
                isRequiredForCore = false,
                kind = PermissionKind.RUNTIME,
                manifestPermission = Manifest.permission.CALL_PHONE,
                supportNote = "অ্যান্ড্রয়েড নীতির কারণে মোবাইল কলের ইন-কল অডিও লাইনে AI-এর কথা সরাসরি পাঠানো সমর্থিত নয়।"
            ),
            PermissionItemState(
                id = "notifications",
                title = "নোটিফিকেশন",
                reason = "রিমাইন্ডার অ্যালার্ট ও কথা বলুন নোটিফিকেশনের জন্য।",
                isGranted = notifPostGranted,
                isRequiredForCore = false,
                kind = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    PermissionKind.RUNTIME
                } else {
                    PermissionKind.APP_DETAILS_SETTINGS
                },
                manifestPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.POST_NOTIFICATIONS
                } else {
                    null
                }
            ),
            PermissionItemState(
                id = "overlay",
                title = "ফ্লোটিং অর্ভ ওভারলে",
                reason = "সক্রিয় ভয়েস সেশনে অন্য অ্যাপের ওপর AYRA অর্ভ দেখাতে ও ট্যাপ-টু-টক ব্যবহার করতে প্রয়োজন।",
                isGranted = isOverlayGranted(),
                isRequiredForCore = false,
                kind = PermissionKind.OVERLAY_SETTINGS,
                statusBadge = if (isOverlayGranted()) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "accessibility",
                title = "অ্যাক্সেসিবিলিটি",
                reason = "হোয়াটসঅ্যাপ, টিকটক অটোমেশন ও অনুরোধ করলে স্ক্রিন পড়তে প্রয়োজন।",
                isGranted = isAccessibilityEnabled(),
                isRequiredForCore = false,
                kind = PermissionKind.ACCESSIBILITY_SETTINGS,
                statusBadge = if (isAccessibilityEnabled()) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "screen_capture",
                title = "স্ক্রিন ক্যাপচার ও OCR",
                reason = "অ্যাক্সেসিবিলিটি না পাওয়া গেলে আপনার অনুরোধে স্ক্রিনের লেখা ও ছবি থেকে অন-ডিভাইস টেক্সট পড়তে প্রয়োজন।",
                isGranted = ScreenCaptureManager.isCaptureActive.value,
                isRequiredForCore = false,
                kind = PermissionKind.SCREEN_CAPTURE_CONSENT,
                statusBadge = if (ScreenCaptureManager.isCaptureActive.value) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "location",
                title = "লোকেশন",
                reason = "আপনি চাইলে আপনার বর্তমান লোকেশন বা স্থানীয় আবহাওয়া জানাতে প্রয়োজন।",
                isGranted = isRuntimeGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    isRuntimeGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
                isRequiredForCore = false,
                kind = PermissionKind.RUNTIME,
                manifestPermission = Manifest.permission.ACCESS_FINE_LOCATION
            ),
            PermissionItemState(
                id = "notification_access",
                title = "নোটিফিকেশন পাঠক",
                reason = "অনুরোধ বা প্রোঅ্যাক্টিভ মোডে আগত নোটিফিকেশন পড়ে শোনাতে প্রয়োজন (OTP/পিন বাদে)।",
                isGranted = isNotificationListenerEnabled(),
                isRequiredForCore = false,
                kind = PermissionKind.NOTIFICATION_LISTENER_SETTINGS,
                statusBadge = if (isNotificationListenerEnabled()) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "exact_alarm",
                title = "সঠিক সময়ের রিমাইন্ডার",
                reason = "নির্ধারিত সময়ে ঠিকমতো রিমাইন্ডার অ্যালার্ট বাজাতে প্রয়োজন।",
                isGranted = isExactAlarmGranted(),
                isRequiredForCore = false,
                kind = PermissionKind.EXACT_ALARM_SETTINGS,
                statusBadge = if (isExactAlarmGranted()) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "battery_optimization",
                title = "ব্যাটারি অপ্টিমাইজেশন ছাড়",
                reason = "ফোনের ব্যাকগ্রাউন্ডে নোটিফিকেশন, ফ্লোটিং অর্ভ ও ওয়েক ওয়ার্ড সচল রাখতে সেটিংস থেকে Unrestricted নির্বাচন করুন।",
                isGranted = batteryIgnored,
                isRequiredForCore = false,
                kind = PermissionKind.BATTERY_OPTIMIZATION_SETTINGS,
                statusBadge = if (batteryIgnored) {
                    PermissionStatusBadge.GRANTED
                } else {
                    PermissionStatusBadge.NEEDS_USER_ACTION
                }
            ),
            PermissionItemState(
                id = "answer_calls",
                title = "আগত কল রিসিভ (Answer Calls)",
                reason = "ভয়েস কমান্ডের মাধ্যমে ইনকামিং ফোন কল রিসিভ করতে প্রয়োজন।",
                isGranted = answerCallsGranted,
                isRequiredForCore = false,
                kind = if (answerCallsSupported) PermissionKind.RUNTIME else PermissionKind.APP_DETAILS_SETTINGS,
                manifestPermission = if (answerCallsSupported) Manifest.permission.ANSWER_PHONE_CALLS else null,
                statusBadge = when {
                    !answerCallsSupported -> PermissionStatusBadge.UNSUPPORTED
                    answerCallsGranted -> PermissionStatusBadge.GRANTED
                    else -> PermissionStatusBadge.NOT_GRANTED
                },
                supportNote = if (!answerCallsSupported) {
                    "এই অ্যান্ড্রয়েড সংস্করণে (API ${Build.VERSION.SDK_INT}) ভয়েস দিয়ে কল রিসিভ API সমর্থিত নয়।"
                } else {
                    ""
                }
            ),
            PermissionItemState(
                id = "wake_word_ambient",
                title = "\"Hey AYRA\" ও অ্যাম্বিয়েন্ট মোড",
                reason = "ফ্লোটিং অর্ভ ফোরগ্রাউন্ড সার্ভিস চালু থাকা অবস্থায় কম-পাওয়ার ভয়েস সনাক্তকরণ।",
                isGranted = micGranted && batteryIgnored,
                isRequiredForCore = false,
                kind = if (!micGranted) PermissionKind.RUNTIME else PermissionKind.BATTERY_OPTIMIZATION_SETTINGS,
                manifestPermission = if (!micGranted) Manifest.permission.RECORD_AUDIO else null,
                statusBadge = when {
                    !micGranted -> PermissionStatusBadge.NOT_GRANTED
                    !batteryIgnored -> PermissionStatusBadge.RESTRICTED
                    else -> PermissionStatusBadge.GRANTED
                },
                supportNote = "সিস্টেম সীমাবদ্ধতা: গভীর ডোজ বা স্ক্রিন লকে সব অ্যান্ড্রয়েড ফোনে অফ-স্ক্রিন ওয়েক ওয়ার্ড কাজ করে না; অর্ভ বা অ্যাপ সক্রিয় রাখলে কাজ করে।"
            ),
            PermissionItemState(
                id = "media_photo_picker",
                title = "গ্যালারি ও ফাইল (Photo Picker / SAF)",
                reason = "গুগল প্লে নীতি মেনে ব্রড স্টোরেজ পারমিশন ছাড়াই অ্যান্ড্রয়েড Photo Picker ও System File Picker দিয়ে ছবি, ভিডিও ও ফাইল নিরাপদে ব্যবহার করা হয়।",
                isGranted = true,
                isRequiredForCore = false,
                kind = PermissionKind.PHOTO_PICKER_INFO,
                statusBadge = PermissionStatusBadge.GRANTED,
                supportNote = "কোনো READ_EXTERNAL_STORAGE / READ_MEDIA_* পারমিশন চাওয়া হয় না; আপনি যখন চান তখনই নির্বাচিত ফাইলে অ্যাক্সেস থাকে।"
            )
        )
    }

    fun buildSettingsIntent(kind: PermissionKind): Intent {
        return when (kind) {
            PermissionKind.OVERLAY_SETTINGS -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            PermissionKind.ACCESSIBILITY_SETTINGS -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            PermissionKind.NOTIFICATION_LISTENER_SETTINGS ->
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            PermissionKind.EXACT_ALARM_SETTINGS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:${context.packageName}")
                )
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            }
            PermissionKind.BATTERY_OPTIMIZATION_SETTINGS -> Intent(
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            )
            PermissionKind.SCREEN_CAPTURE_CONSENT,
            PermissionKind.APP_DETAILS_SETTINGS,
            PermissionKind.PHOTO_PICKER_INFO,
            PermissionKind.RUNTIME -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
