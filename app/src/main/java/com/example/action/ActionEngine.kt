package com.example.action

import android.Manifest
import android.app.ActivityManager
import android.app.SearchManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.accessibility.ScreenActionResult
import com.example.accessibility.ScreenEngine
import com.example.ai.AyraIntentType
import com.example.ai.AyraTurnPlan
import com.example.data.local.ActionTimelineEntity
import kotlinx.coroutines.delay
import java.net.URLEncoder
import java.util.UUID

data class ActionExecutionRecord(
    val actionId: String = UUID.randomUUID().toString(),
    val taskId: String,
    val stepLabel: String,
    val previousState: String = "",
    val currentState: String = "",
    val expectedResult: String = "",
    val actualResult: String = "",
    val error: String = "",
    val retryCount: Int = 0,
    val verifiedOnScreen: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toTimelineEntity(status: String, turnId: String = ""): ActionTimelineEntity = ActionTimelineEntity(
        id = actionId,
        taskId = taskId,
        turnId = turnId,
        actionId = actionId,
        stepLabel = stepLabel,
        previousState = previousState,
        currentState = currentState,
        expectedResult = expectedResult,
        actualResult = if (verifiedOnScreen && actualResult.isNotBlank()) {
            "$actualResult (স্ক্রিনে যাচাইকৃত)"
        } else {
            actualResult
        },
        errorMessage = error,
        retryCount = retryCount,
        status = status,
        createdAtMs = timestampMs,
        syncedToCloud = false
    )
}

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val normalizedDigits: String = phoneNumber.filter { it.isDigit() }
)

enum class DisambiguationActionKind {
    PHONE_CALL,
    SMS,
    WHATSAPP_MESSAGE,
    WHATSAPP_CALL,
    SHARE_LOCATION_WHATSAPP,
    SHARE_LOCATION_SMS
}

sealed interface ContactResolutionResult {
    data object Empty : ContactResolutionResult
    data class Resolved(val contact: ContactMatch) : ContactResolutionResult
    data class Ambiguous(val matches: List<ContactMatch>) : ContactResolutionResult
}

sealed interface PendingSensitiveAction {
    val title: String
    val summary: String

    data class PhoneCall(
        val contactName: String,
        val phoneNumber: String,
        val directCall: Boolean
    ) : PendingSensitiveAction {
        override val title = "ফোন কল নিশ্চিত করুন"
        override val summary = if (directCall) {
            "$contactName ($phoneNumber)-কে সরাসরি কল করা হবে"
        } else {
            "$contactName ($phoneNumber)-এর জন্য ডায়ালার খোলা হবে"
        }
    }

    data class SmsCompose(
        val recipientName: String,
        val phoneNumber: String,
        val messageBody: String
    ) : PendingSensitiveAction {
        override val title = "SMS নিশ্চিত করুন"
        override val summary = "$recipientName ($phoneNumber)-কে SMS প্রস্তুত: \"$messageBody\""
    }

    data class WhatsAppPrepare(
        val recipientName: String,
        val phoneNumber: String,
        val messageBody: String,
        val packageName: String,
        val isGroupChat: Boolean = false,
        val trustedAutoSend: Boolean = false
    ) : PendingSensitiveAction {
        override val title = if (messageBody.isBlank()) "হোয়াটসঅ্যাপ চ্যাট নিশ্চিত করুন" else "হোয়াটসঅ্যাপ মেসেজ নিশ্চিত করুন"
        override val summary = when {
            isGroupChat && messageBody.isBlank() ->
                "\"$recipientName\" হোয়াটসঅ্যাপ গ্রুপ খোলা হবে"
            isGroupChat ->
                "\"$recipientName\" গ্রুপ খুলে মেসেজ লেখা হবে: \"$messageBody\""
            messageBody.isBlank() ->
                "$recipientName ($phoneNumber)-এর হোয়াটসঅ্যাপ চ্যাট খোলা হবে"
            trustedAutoSend ->
                "$recipientName ($phoneNumber)-কে মেসেজ পাঠানো হবে: \"$messageBody\""
            else ->
                "$recipientName ($phoneNumber)-এর চ্যাটে মেসেজ প্রস্তুত করা হবে: \"$messageBody\""
        }
    }

    data class WhatsAppCall(
        val recipientName: String,
        val phoneNumber: String,
        val packageName: String,
        val voipDataUri: Uri? = null
    ) : PendingSensitiveAction {
        override val title = "হোয়াটসঅ্যাপ কল নিশ্চিত করুন"
        override val summary = "$recipientName ($phoneNumber)-কে হোয়াটসঅ্যাপ ভয়েস কল করা হবে"
    }

    data class LocationShare(
        val recipientName: String,
        val phoneNumber: String,
        val mapsUrl: String,
        val messageBody: String,
        val viaWhatsApp: Boolean,
        val whatsappPackageName: String? = null
    ) : PendingSensitiveAction {
        override val title = "লোকেশন শেয়ার নিশ্চিত করুন"
        override val summary = "$recipientName ($phoneNumber)-কে ${if (viaWhatsApp) "হোয়াটসঅ্যাপে" else "SMS-এ"} পাঠানো হবে:\n\"$messageBody\""
    }

    data class YouTubeUploadDraft(
        val videoTitle: String,
        val description: String = ""
    ) : PendingSensitiveAction {
        override val title: String = "ইউটিউব ভিডিও আপলোড নিশ্চিত করুন"
        override val summary: String = buildString {
            append("ইউটিউব/স্টুডিও আপলোড স্ক্রিন প্রস্তুত করা হবে")
            if (videoTitle.isNotBlank()) append("\nশিরোনাম: $videoTitle")
            if (description.isNotBlank()) append("\nবিবরণ: $description")
            append("\n(চূড়ান্ত Publish বাটন আপনি নিজে নিশ্চিত করবেন)")
        }
    }

    data class MediaDelete(
        val mediaUri: Uri?,
        val displayName: String,
        val isVideo: Boolean = false
    ) : PendingSensitiveAction {
        override val title: String = if (isVideo) "ভিডিও Delete নিশ্চিত করুন" else "ছবি Delete নিশ্চিত করুন"
        override val summary: String = buildString {
            append("\"$displayName\" ফাইলটি স্থায়ীভাবে মুছে ফেলার আগে সিস্টেম কনফার্মেশন নেওয়া হবে।")
            if (mediaUri != null) append("\nউৎস: ${mediaUri.lastPathSegment ?: mediaUri.toString()}")
        }
    }
}

sealed interface ActionOutcome {
    data class Executed(val message: String) : ActionOutcome
    data class Failed(val reason: String) : ActionOutcome
    data class NeedsConfirmation(val pending: PendingSensitiveAction, val message: String) : ActionOutcome
    data class NeedsDisambiguation(
        val query: String,
        val matches: List<ContactMatch>,
        val kind: DisambiguationActionKind,
        val messageBody: String,
        val message: String
    ) : ActionOutcome
    data class MissingPermission(val permission: String, val reason: String) : ActionOutcome
}

class NonIdempotentActionGuard(
    private val dedupWindowMs: Long = DEFAULT_DEDUP_WINDOW_MS
) {
    private val recentFingerprints = LinkedHashMap<String, Long>()

    @Synchronized
    fun checkAndMark(fingerprint: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = fingerprint.trim().lowercase()
        if (clean.isBlank()) return true
        val iterator = recentFingerprints.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMs - entry.value > dedupWindowMs) {
                iterator.remove()
            }
        }
        val prevMs = recentFingerprints[clean]
        if (prevMs != null && (nowMs - prevMs) <= dedupWindowMs) {
            return false
        }
        recentFingerprints[clean] = nowMs
        return true
    }

    @Synchronized
    fun clear() {
        recentFingerprints.clear()
    }

    companion object {
        const val DEFAULT_DEDUP_WINDOW_MS = 6_000L
    }
}

enum class AppInstallAvailability {
    INSTALLED,
    PLAY_STORE_ONLY,
    NOT_FOUND
}

data class AppPlayStoreResolution(
    val availability: AppInstallAvailability,
    val appLabel: String,
    val packageName: String? = null,
    val playStoreUrl: String? = null,
    val explanationBn: String
)

class ActionEngine(
    private val context: Context,
    val nonIdempotentGuard: NonIdempotentActionGuard = NonIdempotentActionGuard()
) {

    fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun isPackageInstalled(packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resolveWhatsAppPackage(): String? {
        return when {
            isPackageInstalled("com.whatsapp") -> "com.whatsapp"
            isPackageInstalled("com.whatsapp.w4b") -> "com.whatsapp.w4b"
            else -> null
        }
    }

    fun findLaunchableApp(queryName: String): Pair<String, String>? {
        return when (val res = resolveLaunchableAppCandidate(queryName)) {
            is AppLaunchResolution.Matched -> res.appLabel to res.packageName
            else -> null
        }
    }

    @Volatile
    private var cachedLauncherApps: List<Pair<String, String>>? = null

    fun warmUpLauncherIndex(): List<Pair<String, String>> {
        val cached = cachedLauncherApps
        if (cached != null) return cached
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val activities = runCatching {
            context.packageManager.queryIntentActivities(launcherIntent, 0)
        }.getOrDefault(emptyList())
        val pairs = activities.map { resolveInfo ->
            val label = resolveInfo.loadLabel(context.packageManager).toString()
            val pkg = resolveInfo.activityInfo.packageName
            label to pkg
        }
        cachedLauncherApps = pairs
        return pairs
    }

    fun resolveLaunchableAppCandidate(queryName: String): AppLaunchResolution {
        val cleanedQuery = cleanAppQueryForMatching(queryName)
        if (cleanedQuery.isBlank()) {
            return AppLaunchResolution.NotFound(queryName)
        }

        val canonicalPackages = resolveCanonicalAppAliases(cleanedQuery)
        if (canonicalPackages.isNotEmpty()) {
            for (pkg in canonicalPackages) {
                if (isPackageInstalled(pkg)) {
                    val appLabel = runCatching {
                        val info = context.packageManager.getApplicationInfo(pkg, 0)
                        context.packageManager.getApplicationLabel(info).toString()
                    }.getOrDefault(queryName.trim())
                    return AppLaunchResolution.Matched(appLabel, pkg)
                }
            }
            // Known canonical app (e.g. YouTube/TikTok) not installed — NEVER fall through to match a random unrelated app!
            return AppLaunchResolution.NotFound(cleanedQuery, canonicalKnownAppMissing = true)
        }

        val installedPairs = warmUpLauncherIndex()
        return selectBestLaunchableCandidate(cleanedQuery, installedPairs)
    }

    /**
     * Strictly separates installed launchable apps from apps only referenced on Play Store
     * so AYRA never falsely claims an un-installed Play Store app is installed or launched.
     */
    fun resolveAppOrPlayStoreState(rawQuery: String): AppPlayStoreResolution {
        val clean = cleanAppQueryForMatching(rawQuery)
        when (val installed = resolveLaunchableAppCandidate(rawQuery)) {
            is AppLaunchResolution.Matched -> {
                return AppPlayStoreResolution(
                    availability = AppInstallAvailability.INSTALLED,
                    appLabel = installed.appLabel,
                    packageName = installed.packageName,
                    explanationBn = "\"${installed.appLabel}\" এই ফোনে ইনস্টল করা আছে।"
                )
            }
            is AppLaunchResolution.Ambiguous -> {
                val first = installed.candidates.first()
                return AppPlayStoreResolution(
                    availability = AppInstallAvailability.INSTALLED,
                    appLabel = first.first,
                    packageName = first.second,
                    explanationBn = "একাধিক মিল পাওয়া গেছে: ${installed.candidates.joinToString(", ") { it.first }}।"
                )
            }
            is AppLaunchResolution.NotFound -> {
                val canonical = resolveCanonicalAppAliases(rawQuery)
                val targetPkg = canonical.firstOrNull()
                if (targetPkg != null || "play store" in rawQuery.lowercase() || "প্লে স্টোর" in rawQuery.lowercase() || "install" in rawQuery.lowercase() || "ইনস্টল" in rawQuery.lowercase()) {
                    val url = if (targetPkg != null) {
                        "https://play.google.com/store/apps/details?id=$targetPkg"
                    } else {
                        "https://play.google.com/store/search?q=${URLEncoder.encode(clean.ifBlank { rawQuery }, "UTF-8")}&c=apps"
                    }
                    return AppPlayStoreResolution(
                        availability = AppInstallAvailability.PLAY_STORE_ONLY,
                        appLabel = clean.ifBlank { rawQuery },
                        packageName = targetPkg,
                        playStoreUrl = url,
                        explanationBn = "\"${clean.ifBlank { rawQuery }}\" এই ফোনে ইনস্টল নেই — শুধু Play Store-এ খোঁজার/ইনস্টলের জন্য আছে।"
                    )
                }
                return AppPlayStoreResolution(
                    availability = AppInstallAvailability.NOT_FOUND,
                    appLabel = clean.ifBlank { rawQuery },
                    explanationBn = "\"${clean.ifBlank { rawQuery }}\" অ্যাপটি ফোনে ইনস্টল করা নেই।"
                )
            }
        }
    }

    suspend fun launchAppByName(appName: String): ActionOutcome {
        val clean = cleanAppQueryForMatching(appName)
        when (val resolution = resolveLaunchableAppCandidate(appName)) {
            is AppLaunchResolution.NotFound -> {
                if ("facebook" in clean || "ফেসবুক" in clean) {
                    return openBrowser("https://www.facebook.com")
                }
                if ("youtube" in clean || "ইউটিউব" in clean) {
                    return openYouTube("")
                }
                return ActionOutcome.Failed("\"${clean.ifBlank { appName }}\" অ্যাপটি এই ফোনে ইনস্টল করা নেই।")
            }

            is AppLaunchResolution.Ambiguous -> {
                val options = resolution.candidates.take(3).joinToString(", ") { it.first }
                return ActionOutcome.Failed("কোন অ্যাপটি খুলতে চাও বুঝতে পারিনি ($options)। স্পষ্ট করে নাম বলো।")
            }

            is AppLaunchResolution.Matched -> {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(resolution.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                } ?: return ActionOutcome.Failed("${resolution.appLabel} সরাসরি খোলা যাচ্ছে না।")

                return try {
                    context.startActivity(launchIntent)
                    val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
                    if (accessReady) {
                        val becameForeground = ScreenEngine.waitForPackageForeground(
                            expectedPackages = setOf(resolution.packageName),
                            timeoutMs = 1800L
                        )
                        val fg = ScreenEngine.currentForegroundPackage().orEmpty()
                        if (!becameForeground &&
                            fg.isNotBlank() &&
                            fg != resolution.packageName &&
                            fg != context.packageName &&
                            !fg.startsWith("com.android.systemui") &&
                            !fg.contains("launcher", ignoreCase = true)
                        ) {
                            return ActionOutcome.Failed(
                                "${resolution.appLabel} খোলার চেষ্টা করা হয়েছে, কিন্তু সামনে অন্য অ্যাপ ($fg) দেখা যাচ্ছে।"
                            )
                        }
                    }
                    ActionOutcome.Executed("${resolution.appLabel} খোলা হয়েছে।")
                } catch (e: Exception) {
                    ActionOutcome.Failed("${resolution.appLabel} খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
                }
            }
        }
    }

    fun openWhatsAppApp(): ActionOutcome {
        val pkg = resolveWhatsAppPackage()
            ?: return ActionOutcome.Failed("এই ফোনে হোয়াটসঅ্যাপ ইনস্টল করা নেই।")
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return ActionOutcome.Failed("হোয়াটসঅ্যাপ সরাসরি খোলা যাচ্ছে না।")
        return try {
            context.startActivity(intent)
            ActionOutcome.Executed("হোয়াটসঅ্যাপ খোলা হয়েছে।")
        } catch (e: Exception) {
            ActionOutcome.Failed("হোয়াটসঅ্যাপ খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
        }
    }

    fun openTikTok(): ActionOutcome {
        val pkg = listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")
            .firstOrNull { isPackageInstalled(it) }
        if (pkg != null) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent != null) {
                return try {
                    context.startActivity(intent)
                    ActionOutcome.Executed("টিকটক খোলা হয়েছে।")
                } catch (e: Exception) {
                    ActionOutcome.Failed("টিকটক খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
                }
            }
        }
        return ActionOutcome.Failed("এই ফোনে TikTok অ্যাপ ইনস্টল করা নেই।")
    }

    fun openDeveloperWhatsApp(phoneNumber: String = "+8801796103936"): ActionOutcome {
        val pkg = resolveWhatsAppPackage()
            ?: return ActionOutcome.Failed("হোয়াটসঅ্যাপ ইনস্টল করা নেই। ডেভেলপার নম্বর: 01796103936")
        val digits = phoneNumber.filter { it.isDigit() }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits")).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome.Executed("ডেভেলপার শাহীর হোয়াটসঅ্যাপ চ্যাট (01796103936) খোলা হয়েছে।")
        } catch (e: Exception) {
            ActionOutcome.Failed("ডেভেলপারের হোয়াটসঅ্যাপ খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
        }
    }

    suspend fun openYouTube(searchQuery: String = "", ordinalIndex: Int? = null): ActionOutcome {
        val trimmed = searchQuery.trim()
        val ytInstalled = isPackageInstalled("com.google.android.youtube")
        val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value

        if (trimmed.isNotBlank()) {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")

            if (ytInstalled) {
                val appSearchIntent = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra(SearchManager.QUERY, trimmed)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val canHandleAppSearch = appSearchIntent.resolveActivity(context.packageManager) != null
                if (canHandleAppSearch) {
                    val launched = runCatching {
                        context.startActivity(appSearchIntent)
                        true
                    }.getOrDefault(false)
                    if (launched) {
                        if (accessReady) {
                            ScreenEngine.waitForPackageForeground(setOf("com.google.android.youtube"), 2000L)
                            val fg = ScreenEngine.currentForegroundPackage()
                            if (fg == "com.google.android.youtube") {
                                val screenSnap = (ScreenEngine.readCurrentScreen() as? com.example.accessibility.ScreenReadResult.Success)?.snapshot
                                val queryVisible = screenSnap?.visibleTexts?.any { it.contains(trimmed, ignoreCase = true) } == true
                                if (!queryVisible) {
                                    ScreenEngine.searchInYouTube(trimmed)
                                    ScreenEngine.waitForCondition(1400L) {
                                        val s = (ScreenEngine.readCurrentScreen() as? com.example.accessibility.ScreenReadResult.Success)?.snapshot
                                        s?.orderedElements?.isNotEmpty() == true
                                    }
                                }
                                if (ordinalIndex != null) {
                                    return clickYouTubeNthVideoAndVerify(ordinalIndex, trimmed)
                                }
                                return ActionOutcome.Executed("ইউটিউব খুলে \"$trimmed\" সার্চ করা হয়েছে।")
                            }
                        } else {
                            return ActionOutcome.Executed("ইউটিউবে \"$trimmed\" সার্চ চালু করা হয়েছে।")
                        }
                    }
                }
            }

            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                if (ytInstalled) setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(viewIntent)
                if (ytInstalled && accessReady) {
                    ScreenEngine.waitForPackageForeground(setOf("com.google.android.youtube"), 2000L)
                    val fg = ScreenEngine.currentForegroundPackage()
                    if (fg == "com.google.android.youtube") {
                        val screenSnap = (ScreenEngine.readCurrentScreen() as? com.example.accessibility.ScreenReadResult.Success)?.snapshot
                        val queryVisible = screenSnap?.visibleTexts?.any { it.contains(trimmed, ignoreCase = true) } == true
                        if (!queryVisible) {
                            ScreenEngine.searchInYouTube(trimmed)
                        }
                        if (ordinalIndex != null) {
                            return clickYouTubeNthVideoAndVerify(ordinalIndex, trimmed)
                        }
                    }
                }
                ActionOutcome.Executed("ইউটিউবে \"$trimmed\" সার্চ করা হয়েছে।")
            } catch (e: Exception) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    ActionOutcome.Executed("ব্রাউজারে ইউটিউব খুলে \"$trimmed\" সার্চ করা হয়েছে।")
                }.getOrElse {
                    ActionOutcome.Failed("ইউটিউব সার্চ চালু করা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
                }
            }
        }

        if (ordinalIndex != null && accessReady) {
            val fgNow = ScreenEngine.currentForegroundPackage()
            if (fgNow == "com.google.android.youtube") {
                return clickYouTubeNthVideoAndVerify(ordinalIndex, "")
            }
        }

        val intent = context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (ytInstalled && accessReady) {
                val ok = ScreenEngine.waitForPackageForeground(setOf("com.google.android.youtube"), 1800L)
                val fg = ScreenEngine.currentForegroundPackage().orEmpty()
                if (!ok && fg.isNotBlank() && fg != "com.google.android.youtube" && fg != context.packageName) {
                    return ActionOutcome.Failed("ইউটিউব খোলার চেষ্টা করা হয়েছে, কিন্তু সামনে অন্য অ্যাপ ($fg) দেখা যাচ্ছে।")
                }
                if (ordinalIndex != null) {
                    return clickYouTubeNthVideoAndVerify(ordinalIndex, "")
                }
            }
            ActionOutcome.Executed("ইউটিউব খোলা হয়েছে।")
        } catch (e: Exception) {
            ActionOutcome.Failed("ইউটিউব খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
        }
    }

    private suspend fun clickYouTubeNthVideoAndVerify(ordinalIndex: Int, queryLabel: String): ActionOutcome {
        if (!ScreenEngine.isUserAssistanceEnabled.value || !ScreenEngine.isServiceEnabledInSystem.value) {
            return ActionOutcome.Failed("ইউটিউবের ${ordinalIndex} নম্বর ভিডিও খুলতে অ্যাক্সেসিবিলিটি অনুমতি চালু থাকতে হবে।")
        }
        ScreenEngine.waitForCondition(1500L) {
            ScreenEngine.currentForegroundPackage() == "com.google.android.youtube"
        }
        var res = ScreenEngine.clickResultByOrdinal(ordinalIndex)
        if (res is ScreenActionResult.Failed && ordinalIndex > 3) {
            // Adaptive scroll down once and retry Nth card selection
            ScreenEngine.scrollScreen(forward = true)
            delay(500L)
            res = ScreenEngine.clickResultByOrdinal(ordinalIndex)
        }
        return when (res) {
            is ScreenActionResult.Success -> {
                val playerOpened = ScreenEngine.waitForCondition(1800L) {
                    ScreenEngine.inspectYouTubePlayerActive()
                }
                val prefix = if (queryLabel.isNotBlank()) "ইউটিউবে \"$queryLabel\" থেকে " else "ইউটিউবে "
                if (playerOpened) {
                    ActionOutcome.Executed("${prefix}${res.message} প্লেয়ার সক্রিয় আছে।")
                } else {
                    ActionOutcome.Executed("${prefix}${res.message}")
                }
            }
            is ScreenActionResult.Failed -> ActionOutcome.Failed(res.reason)
        }
    }

    fun prepareYouTubeUploadDraft(title: String, description: String = ""): ActionOutcome {
        if (!isPackageInstalled("com.google.android.youtube") &&
            !isPackageInstalled("com.google.android.apps.youtube.creator")
        ) {
            return ActionOutcome.Failed("এই ফোনে ইউটিউব বা ইউটিউব স্টুডিও অ্যাপ ইনস্টল করা নেই।")
        }
        return ActionOutcome.NeedsConfirmation(
            pending = PendingSensitiveAction.YouTubeUploadDraft(
                videoTitle = title.trim(),
                description = description.trim()
            ),
            message = "ইউটিউব ভিডিও আপলোড সহকারী প্রস্তুত। ভিডিও বাছাই ও চূড়ান্ত Publish আপনি নিজে নিশ্চিত করবেন। এগোতে নিশ্চিত করুন।"
        )
    }

    fun openBrowser(urlOrQuery: String = ""): ActionOutcome {
        val trimmed = urlOrQuery.trim()
        val uri = when {
            trimmed.isBlank() -> Uri.parse("https://www.google.com")
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> Uri.parse(trimmed)
            "." in trimmed && " " !in trimmed -> Uri.parse("https://$trimmed")
            else -> Uri.parse("https://www.google.com/search?q=${URLEncoder.encode(trimmed, "UTF-8")}")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome.Executed("ব্রাউজার খোলা হয়েছে।")
        } catch (_: Exception) {
            ActionOutcome.Failed("লিঙ্কটি খোলার জন্য কোনো ব্রাউজার পাওয়া যায়নি।")
        }
    }

    fun openSettings(section: String = ""): ActionOutcome {
        val action = when {
            "wifi" in section.lowercase() || "wi-fi" in section.lowercase() || "ওয়াইফাই" in section -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" in section.lowercase() || "ব্লুটুথ" in section -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" in section.lowercase() || "ডিসপ্লে" in section -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" in section.lowercase() || "সাউন্ড" in section -> Settings.ACTION_SOUND_SETTINGS
            "battery" in section.lowercase() || "ব্যাটারি" in section -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "accessibility" in section.lowercase() || "অ্যাক্সেসিবিলিটি" in section -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "location" in section.lowercase() || "লোকেশন" in section -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionOutcome.Executed("অ্যান্ড্রয়েড সেটিংস খোলা হয়েছে।")
        } catch (e: Exception) {
            ActionOutcome.Failed("সেটিংস খোলা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
        }
    }

    fun openCamera(): ActionOutcome {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome.Executed("ক্যামেরা খোলা হয়েছে।")
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ActionOutcome.Executed("ক্যামেরা চালু করা হয়েছে।")
            } catch (_: Exception) {
                ActionOutcome.Failed("ফোনের ক্যামেরা অ্যাপ পাওয়া যায়নি।")
            }
        }
    }

    fun openGallery(): ActionOutcome {
        val candidates = buildList {
            add(
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            listOf(
                "com.google.android.apps.photos",
                "com.android.gallery3d",
                "com.hmdglobal.app.gallery",
                "com.sec.android.gallery3d",
                "com.miui.gallery"
            ).forEach { pkg ->
                if (isPackageInstalled(pkg)) {
                    context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }?.let { add(it) }
                }
            }
            add(
                Intent(Intent.ACTION_VIEW).apply {
                    setType("image/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
        for (intent in candidates) {
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) {
                return ActionOutcome.Executed("গ্যালারি / ফটোস অ্যাপ খোলা হয়েছে (ব্রড স্টোরেজ পারমিশন ছাড়াই নিরাপদ সিস্টেম অ্যাক্সেস)।")
            }
        }
        return ActionOutcome.Failed("এই ফোনে গ্যালারি বা ফটোস অ্যাপ পাওয়া যায়নি।")
    }

    fun prepareMediaDelete(
        mediaUri: Uri?,
        displayName: String = "",
        isVideo: Boolean = false
    ): ActionOutcome {
        val label = displayName.trim().ifBlank {
            mediaUri?.lastPathSegment ?: if (isVideo) "নির্বাচিত ভিডিও" else "নির্বাচিত ছবি"
        }
        return ActionOutcome.NeedsConfirmation(
            pending = PendingSensitiveAction.MediaDelete(
                mediaUri = mediaUri,
                displayName = label,
                isVideo = isVideo
            ),
            message = "\"$label\" মুছে ফেলতে নিশ্চিত করো। গুগল প্লে নীতি মেনে সিস্টেম অনুমতি ছাড়া কোনো ফাইল Delete হবে না।"
        )
    }

    fun setAlarm(hour: Int, minute: Int, label: String = "AYRA AI অ্যালার্ম"): ActionOutcome {
        if (hour !in 0..23 || minute !in 0..59) {
            return ActionOutcome.Failed("সঠিক অ্যালার্মের সময় বলো (ঘণ্টা ০-২৩, মিনিট ০-৫৯)।")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "AYRA AI অ্যালার্ম" })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val hh = hour.toString().padStart(2, '0')
            val mm = minute.toString().padStart(2, '0')
            ActionOutcome.Executed("ক্লক অ্যাপে $hh:$mm সময়ে অ্যালার্ম প্রস্তুত করা হয়েছে।")
        } catch (_: Exception) {
            ActionOutcome.Failed("অ্যালার্ম সেট করার জন্য ক্লক অ্যাপ পাওয়া যায়নি।")
        }
    }

    fun searchContacts(query: String): Result<List<ContactMatch>> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return Result.failure(SecurityException("READ_CONTACTS permission is not granted."))
        }
        val trimmed = query.trim()
        if (trimmed.isBlank()) return Result.success(emptyList())

        val seenKeys = HashSet<String>()
        val results = mutableListOf<ContactMatch>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$trimmed%")

        return try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && results.size < 8) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    val norm = normalizeDigitsTail(num)
                    val dedupeKey = "${name.lowercase()}|$norm"
                    if (name.isNotBlank() && num.isNotBlank() && seenKeys.add(dedupeKey)) {
                        results.add(ContactMatch(name, num, norm))
                    }
                }
            }
            if (results.isEmpty()) {
                val variants = buildContactSearchVariants(trimmed)
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext() && results.size < 8) {
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                        val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                        val lowerName = name.lowercase()
                        val matchedVariant = variants.any { v -> v.length >= 2 && v in lowerName }
                        if (matchedVariant && name.isNotBlank() && num.isNotBlank()) {
                            val norm = normalizeDigitsTail(num)
                            val dedupeKey = "${lowerName}|$norm"
                            if (seenKeys.add(dedupeKey)) {
                                results.add(ContactMatch(name, num, norm))
                            }
                        }
                    }
                }
            }
            Result.success(results)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun lookupWhatsAppVoipUri(phoneNumber: String): Uri? {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return null
        val targetTail = normalizeDigitsTail(phoneNumber)
        if (targetTail.length < 6) return null

        val projection = arrayOf(
            ContactsContract.Data._ID,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA3
        )
        val selection = "${ContactsContract.Data.MIMETYPE} = ?"
        val args = arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.voip.call")

        return runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                selection,
                args,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
                val data1Idx = cursor.getColumnIndex(ContactsContract.Data.DATA1)
                val data3Idx = cursor.getColumnIndex(ContactsContract.Data.DATA3)
                while (cursor.moveToNext()) {
                    val rowId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val raw1 = if (data1Idx >= 0) cursor.getString(data1Idx).orEmpty() else ""
                    val raw3 = if (data3Idx >= 0) cursor.getString(data3Idx).orEmpty() else ""
                    val combinedTail = normalizeDigitsTail("$raw1 $raw3")
                    if (combinedTail.endsWith(targetTail) || targetTail.endsWith(combinedTail.takeLast(8))) {
                        return@use ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, rowId)
                    }
                }
                null
            }
        }.getOrNull()
    }

    fun prepareCall(
        contactOrNumber: String,
        explicitNumber: String = "",
        allowDirectInitiateIfGranted: Boolean = false
    ): ActionOutcome {
        val number = extractExplicitPhone(contactOrNumber, explicitNumber)
        if (number.isNotBlank()) {
            val direct = hasPermission(Manifest.permission.CALL_PHONE)
            val pending = PendingSensitiveAction.PhoneCall(
                contactName = contactOrNumber.ifBlank { number },
                phoneNumber = number,
                directCall = direct
            )
            if (allowDirectInitiateIfGranted && direct) {
                return initiatePhoneCallNow(pending)
            }
            return ActionOutcome.NeedsConfirmation(
                pending = pending,
                message = "$number নম্বরে ${if (direct) "সরাসরি কল করতে" else "ডায়ালার খুলতে"} নিচে নিশ্চিত করো।"
            )
        }
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return ActionOutcome.MissingPermission(
                permission = Manifest.permission.READ_CONTACTS,
                reason = "\"$contactOrNumber\"-কে খুঁজে পেতে কন্টাক্টস অনুমতি প্রয়োজন।"
            )
        }
        val contacts = searchContacts(contactOrNumber).getOrElse {
            return ActionOutcome.Failed("কন্টাক্ট পড়া যায়নি: ${it.localizedMessage ?: "ত্রুটি"}")
        }
        return when (val resolution = disambiguateContacts(contactOrNumber, contacts)) {
            ContactResolutionResult.Empty ->
                ActionOutcome.Failed("\"$contactOrNumber\" নামে কোনো কন্টাক্ট পাওয়া যায়নি।")
            is ContactResolutionResult.Ambiguous ->
                ActionOutcome.NeedsDisambiguation(
                    query = contactOrNumber,
                    matches = resolution.matches,
                    kind = DisambiguationActionKind.PHONE_CALL,
                    messageBody = "",
                    message = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট পাওয়া গেছে। কাকে কল করবে বাছাই করো:"
                )
            is ContactResolutionResult.Resolved -> {
                val match = resolution.contact
                val direct = hasPermission(Manifest.permission.CALL_PHONE)
                val pending = PendingSensitiveAction.PhoneCall(
                    contactName = match.displayName,
                    phoneNumber = match.phoneNumber,
                    directCall = direct
                )
                if (allowDirectInitiateIfGranted && direct) {
                    return initiatePhoneCallNow(pending)
                }
                ActionOutcome.NeedsConfirmation(
                    pending = pending,
                    message = "${match.displayName} (${match.phoneNumber})-কে ${if (direct) "কল করতে" else "ডায়ালার খুলতে"} নিশ্চিত করো।"
                )
            }
        }
    }

    private fun initiatePhoneCallNow(pending: PendingSensitiveAction.PhoneCall): ActionOutcome {
        val uri = Uri.parse("tel:${Uri.encode(pending.phoneNumber)}")
        val useDirectCall = pending.directCall && hasPermission(Manifest.permission.CALL_PHONE)
        val intent = Intent(if (useDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (useDirectCall) {
                ActionOutcome.Executed("${pending.contactName} (${pending.phoneNumber})-কে সরাসরি কল করছি।")
            } else {
                ActionOutcome.Executed("${pending.contactName} (${pending.phoneNumber})-এর ডায়ালার খোলা হয়েছে।")
            }
        } catch (_: Exception) {
            ActionOutcome.Failed("ফোন কল শুরু করা যায়নি।")
        }
    }

    fun prepareSms(contactOrNumber: String, explicitNumber: String, messageBody: String): ActionOutcome {
        val directNum = extractExplicitPhone(contactOrNumber, explicitNumber)
        if (directNum.isNotBlank()) {
            val resolvedName = contactOrNumber.ifBlank { directNum }
            return ActionOutcome.NeedsConfirmation(
                pending = PendingSensitiveAction.SmsCompose(resolvedName, directNum, messageBody),
                message = "$resolvedName-এর জন্য SMS প্রস্তুত। মেসেজ অ্যাপ খুলতে নিশ্চিত করো।"
            )
        }
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return ActionOutcome.MissingPermission(
                permission = Manifest.permission.READ_CONTACTS,
                reason = "\"$contactOrNumber\"-এর নম্বর খুঁজতে কন্টাক্টস অনুমতি প্রয়োজন।"
            )
        }
        val contacts = searchContacts(contactOrNumber).getOrElse {
            return ActionOutcome.Failed("কন্টাক্ট পড়া যায়নি: ${it.localizedMessage ?: "ত্রুটি"}")
        }
        return when (val resolution = disambiguateContacts(contactOrNumber, contacts)) {
            ContactResolutionResult.Empty ->
                ActionOutcome.Failed("\"$contactOrNumber\" নামে কোনো কন্টাক্ট পাওয়া যায়নি।")
            is ContactResolutionResult.Ambiguous ->
                ActionOutcome.NeedsDisambiguation(
                    query = contactOrNumber,
                    matches = resolution.matches,
                    kind = DisambiguationActionKind.SMS,
                    messageBody = messageBody,
                    message = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট পাওয়া গেছে। সঠিক ব্যক্তি বাছাই করো:"
                )
            is ContactResolutionResult.Resolved ->
                ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.SmsCompose(
                        recipientName = resolution.contact.displayName,
                        phoneNumber = resolution.contact.phoneNumber,
                        messageBody = messageBody
                    ),
                    message = "${resolution.contact.displayName}-এর জন্য SMS প্রস্তুত। মেসেজ অ্যাপ খুলতে নিশ্চিত করো।"
                )
        }
    }

    fun prepareWhatsAppMessage(
        contactOrNumber: String,
        explicitNumber: String,
        messageBody: String,
        isGroupChat: Boolean = false,
        trustedAutoSend: Boolean = false
    ): ActionOutcome {
        val whatsappPkg = resolveWhatsAppPackage()
            ?: return ActionOutcome.Failed("এই ফোনে হোয়াটসঅ্যাপ ইনস্টল করা নেই।")

        if (contactOrNumber.isBlank() && explicitNumber.isBlank()) {
            return openWhatsAppApp()
        }

        if (isGroupChat) {
            val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
            if (!accessReady) {
                return ActionOutcome.Failed(
                    "\"$contactOrNumber\" হোয়াটসঅ্যাপ গ্রুপ স্বয়ংক্রিয়ভাবে খুলতে অনুমতি ট্যাব থেকে অ্যাক্সেসিবিলিটি সার্ভিস চালু করো।"
                )
            }
            val pending = PendingSensitiveAction.WhatsAppPrepare(
                recipientName = contactOrNumber,
                phoneNumber = "",
                messageBody = messageBody,
                packageName = whatsappPkg,
                isGroupChat = true,
                trustedAutoSend = trustedAutoSend
            )
            return ActionOutcome.NeedsConfirmation(
                pending = pending,
                message = "\"$contactOrNumber\" হোয়াটসঅ্যাপ গ্রুপের জন্য মেসেজ প্রস্তুত। এগোতে নিশ্চিত করো।"
            )
        }

        val directNum = extractExplicitPhone(contactOrNumber, explicitNumber, minDigits = 6)
        if (directNum.isNotBlank()) {
            val resolvedName = contactOrNumber.ifBlank { directNum }
            val pending = PendingSensitiveAction.WhatsAppPrepare(
                recipientName = resolvedName,
                phoneNumber = directNum,
                messageBody = messageBody,
                packageName = whatsappPkg,
                isGroupChat = false,
                trustedAutoSend = trustedAutoSend
            )
            return ActionOutcome.NeedsConfirmation(
                pending = pending,
                message = "$resolvedName-কে হোয়াটসঅ্যাপ মেসেজ প্রস্তুত: \"$messageBody\"। পাঠাতে নিশ্চিত করো।"
            )
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return ActionOutcome.MissingPermission(
                permission = Manifest.permission.READ_CONTACTS,
                reason = "হোয়াটসঅ্যাপের জন্য \"$contactOrNumber\"-কে খুঁজতে কন্টাক্টস অনুমতি প্রয়োজন।"
            )
        }

        val contacts = searchContacts(contactOrNumber).getOrElse {
            return ActionOutcome.Failed("কন্টাক্ট খোঁজা যায়নি: ${it.localizedMessage ?: "ত্রুটি"}")
        }

        return when (val resolution = disambiguateContacts(contactOrNumber, contacts)) {
            ContactResolutionResult.Empty -> {
                val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
                if (accessReady) {
                    val pending = PendingSensitiveAction.WhatsAppPrepare(
                        recipientName = contactOrNumber,
                        phoneNumber = "",
                        messageBody = messageBody,
                        packageName = whatsappPkg,
                        isGroupChat = true,
                        trustedAutoSend = trustedAutoSend
                    )
                    ActionOutcome.NeedsConfirmation(
                        pending = pending,
                        message = "কন্টাক্ট লিস্টে \"$contactOrNumber\" পাওয়া যায়নি। হোয়াটসঅ্যাপ চ্যাটে খুঁজতে চাইলে নিশ্চিত করো।"
                    )
                } else {
                    ActionOutcome.Failed("তোমার কন্টাক্ট লিস্টে \"$contactOrNumber\" পাওয়া যায়নি।")
                }
            }
            is ContactResolutionResult.Ambiguous ->
                ActionOutcome.NeedsDisambiguation(
                    query = contactOrNumber,
                    matches = resolution.matches,
                    kind = DisambiguationActionKind.WHATSAPP_MESSAGE,
                    messageBody = messageBody,
                    message = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট আছে। সঠিক ব্যক্তি বাছাই করো:"
                )
            is ContactResolutionResult.Resolved -> {
                val match = resolution.contact
                val pending = PendingSensitiveAction.WhatsAppPrepare(
                    recipientName = match.displayName,
                    phoneNumber = match.phoneNumber,
                    messageBody = messageBody,
                    packageName = whatsappPkg,
                    isGroupChat = false,
                    trustedAutoSend = trustedAutoSend
                )
                ActionOutcome.NeedsConfirmation(
                    pending = pending,
                    message = if (messageBody.isBlank()) {
                        "${match.displayName} (${match.phoneNumber})-এর হোয়াটসঅ্যাপ চ্যাট খুলতে নিশ্চিত করো।"
                    } else {
                        "${match.displayName}-কে হোয়াটসঅ্যাপ মেসেজ প্রস্তুত: \"$messageBody\"। এগোতে নিশ্চিত করো।"
                    }
                )
            }
        }
    }

    fun prepareWhatsAppCall(contactOrNumber: String, explicitNumber: String = ""): ActionOutcome {
        val whatsappPkg = resolveWhatsAppPackage()
            ?: return ActionOutcome.Failed("এই ফোনে হোয়াটসঅ্যাপ ইনস্টল করা নেই।")

        val directNum = extractExplicitPhone(contactOrNumber, explicitNumber, minDigits = 6)
        if (directNum.isNotBlank()) {
            val voipUri = lookupWhatsAppVoipUri(directNum)
            val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
            if (voipUri == null && !accessReady) {
                return ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.WhatsAppCall(
                        recipientName = contactOrNumber.ifBlank { directNum },
                        phoneNumber = directNum,
                        packageName = whatsappPkg,
                        voipDataUri = null
                    ),
                    message = "$directNum-এর সরাসরি কল শর্টকাট পাওয়া যায়নি। চ্যাট খুলতে নিশ্চিত করো।"
                )
            }
            return ActionOutcome.NeedsConfirmation(
                pending = PendingSensitiveAction.WhatsAppCall(
                    recipientName = contactOrNumber.ifBlank { directNum },
                    phoneNumber = directNum,
                    packageName = whatsappPkg,
                    voipDataUri = voipUri
                ),
                message = "${contactOrNumber.ifBlank { directNum }}-কে হোয়াটসঅ্যাপ ভয়েস কল করতে নিশ্চিত করো।"
            )
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return ActionOutcome.MissingPermission(
                permission = Manifest.permission.READ_CONTACTS,
                reason = "হোয়াটসঅ্যাপ কলের জন্য \"$contactOrNumber\"-কে খুঁজতে কন্টাক্টস অনুমতি প্রয়োজন।"
            )
        }
        val contacts = searchContacts(contactOrNumber).getOrElse {
            return ActionOutcome.Failed("কন্টাক্ট খোঁজা যায়নি: ${it.localizedMessage ?: "ত্রুটি"}")
        }
        return when (val resolution = disambiguateContacts(contactOrNumber, contacts)) {
            ContactResolutionResult.Empty ->
                ActionOutcome.Failed("কন্টাক্ট লিস্টে \"$contactOrNumber\" পাওয়া যায়নি।")
            is ContactResolutionResult.Ambiguous ->
                ActionOutcome.NeedsDisambiguation(
                    query = contactOrNumber,
                    matches = resolution.matches,
                    kind = DisambiguationActionKind.WHATSAPP_CALL,
                    messageBody = "",
                    message = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট আছে। কাকে কল করবে বাছাই করো:"
                )
            is ContactResolutionResult.Resolved -> {
                val match = resolution.contact
                val voipUri = lookupWhatsAppVoipUri(match.phoneNumber)
                ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.WhatsAppCall(
                        recipientName = match.displayName,
                        phoneNumber = match.phoneNumber,
                        packageName = whatsappPkg,
                        voipDataUri = voipUri
                    ),
                    message = "${match.displayName} (${match.phoneNumber})-কে হোয়াটসঅ্যাপ ভয়েস কল করতে নিশ্চিত করো।"
                )
            }
        }
    }

    fun prepareLocationShare(
        contactOrNumber: String,
        explicitNumber: String,
        latitude: Double,
        longitude: Double,
        mapsUrl: String,
        preferWhatsApp: Boolean
    ): ActionOutcome {
        val whatsappPkg = if (preferWhatsApp) resolveWhatsAppPackage() else null
        val useWhatsApp = preferWhatsApp && whatsappPkg != null
        val messageBody = "আমার বর্তমান লোকেশন: $mapsUrl"

        val directNum = extractExplicitPhone(contactOrNumber, explicitNumber, minDigits = 3)
        if (directNum.isNotBlank()) {
            val resolvedName = contactOrNumber.ifBlank { directNum }
            return ActionOutcome.NeedsConfirmation(
                pending = PendingSensitiveAction.LocationShare(
                    recipientName = resolvedName,
                    phoneNumber = directNum,
                    mapsUrl = mapsUrl,
                    messageBody = messageBody,
                    viaWhatsApp = useWhatsApp,
                    whatsappPackageName = whatsappPkg
                ),
                message = "তোমার বর্তমান লোকেশন পাওয়া গেছে ($mapsUrl)। $resolvedName-কে পাঠাতে নিশ্চিত করো।"
            )
        }

        if (contactOrNumber.isBlank()) {
            return ActionOutcome.Executed("তোমার বর্তমান লোকেশন: $mapsUrl\nকাকে পাঠাতে চাও বললে আমি প্রস্তুত করে দেব।")
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return ActionOutcome.MissingPermission(
                permission = Manifest.permission.READ_CONTACTS,
                reason = "লোকেশন পাঠানোর আগে \"$contactOrNumber\"-কে খুঁজতে কন্টাক্টস অনুমতি প্রয়োজন।"
            )
        }
        val contacts = searchContacts(contactOrNumber).getOrElse {
            return ActionOutcome.Failed("কন্টাক্ট খোঁজা যায়নি: ${it.localizedMessage ?: "ত্রুটি"}")
        }
        return when (val resolution = disambiguateContacts(contactOrNumber, contacts)) {
            ContactResolutionResult.Empty ->
                ActionOutcome.Failed("\"$contactOrNumber\" কন্টাক্টে পাওয়া যায়নি। তোমার লোকেশন লিঙ্ক: $mapsUrl")
            is ContactResolutionResult.Ambiguous ->
                ActionOutcome.NeedsDisambiguation(
                    query = contactOrNumber,
                    matches = resolution.matches,
                    kind = if (useWhatsApp) {
                        DisambiguationActionKind.SHARE_LOCATION_WHATSAPP
                    } else {
                        DisambiguationActionKind.SHARE_LOCATION_SMS
                    },
                    messageBody = messageBody,
                    message = "\"$contactOrNumber\" নামে একাধিক কন্টাক্ট আছে। কাকে লোকেশন পাঠাবে বাছাই করো:"
                )
            is ContactResolutionResult.Resolved -> {
                val match = resolution.contact
                ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.LocationShare(
                        recipientName = match.displayName,
                        phoneNumber = match.phoneNumber,
                        mapsUrl = mapsUrl,
                        messageBody = messageBody,
                        viaWhatsApp = useWhatsApp,
                        whatsappPackageName = whatsappPkg
                    ),
                    message = "${match.displayName} (${match.phoneNumber})-কে লোকেশন পাঠাতে নিচে নিশ্চিত করো।"
                )
            }
        }
    }

    fun buildActionForSelectedContact(
        contact: ContactMatch,
        kind: DisambiguationActionKind,
        messageBody: String,
        trustedWhatsAppSend: Boolean = false
    ): ActionOutcome {
        return when (kind) {
            DisambiguationActionKind.PHONE_CALL ->
                prepareCall(contact.displayName, contact.phoneNumber)
            DisambiguationActionKind.SMS ->
                prepareSms(contact.displayName, contact.phoneNumber, messageBody)
            DisambiguationActionKind.WHATSAPP_MESSAGE ->
                prepareWhatsAppMessage(
                    contactOrNumber = contact.displayName,
                    explicitNumber = contact.phoneNumber,
                    messageBody = messageBody,
                    isGroupChat = false,
                    trustedAutoSend = trustedWhatsAppSend
                )
            DisambiguationActionKind.WHATSAPP_CALL ->
                prepareWhatsAppCall(contact.displayName, contact.phoneNumber)
            DisambiguationActionKind.SHARE_LOCATION_WHATSAPP -> {
                val pkg = resolveWhatsAppPackage()
                ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.LocationShare(
                        recipientName = contact.displayName,
                        phoneNumber = contact.phoneNumber,
                        mapsUrl = "",
                        messageBody = messageBody,
                        viaWhatsApp = pkg != null,
                        whatsappPackageName = pkg
                    ),
                    message = "${contact.displayName} (${contact.phoneNumber})-কে লোকেশন পাঠাতে নিশ্চিত করো।"
                )
            }
            DisambiguationActionKind.SHARE_LOCATION_SMS ->
                ActionOutcome.NeedsConfirmation(
                    pending = PendingSensitiveAction.LocationShare(
                        recipientName = contact.displayName,
                        phoneNumber = contact.phoneNumber,
                        mapsUrl = "",
                        messageBody = messageBody,
                        viaWhatsApp = false,
                        whatsappPackageName = null
                    ),
                    message = "${contact.displayName} (${contact.phoneNumber})-কে SMS-এ লোকেশন পাঠাতে নিশ্চিত করো।"
                )
        }
    }

    fun buildNonIdempotentFingerprint(pending: PendingSensitiveAction): String {
        return when (pending) {
            is PendingSensitiveAction.PhoneCall -> "call:${normalizeDigitsTail(pending.phoneNumber)}"
            is PendingSensitiveAction.SmsCompose -> "sms:${normalizeDigitsTail(pending.phoneNumber)}:${pending.messageBody.trim().hashCode()}"
            is PendingSensitiveAction.WhatsAppPrepare -> "wa_msg:${pending.recipientName.lowercase()}:${normalizeDigitsTail(pending.phoneNumber)}:${pending.messageBody.trim().hashCode()}"
            is PendingSensitiveAction.WhatsAppCall -> "wa_call:${pending.recipientName.lowercase()}:${normalizeDigitsTail(pending.phoneNumber)}"
            is PendingSensitiveAction.LocationShare -> "loc:${pending.viaWhatsApp}:${normalizeDigitsTail(pending.phoneNumber)}:${pending.mapsUrl}"
            is PendingSensitiveAction.YouTubeUploadDraft -> "yt_draft:${pending.videoTitle.trim()}"
            is PendingSensitiveAction.MediaDelete -> "del:${pending.mediaUri ?: pending.displayName}"
        }
    }

    suspend fun executeConfirmedAction(pending: PendingSensitiveAction): ActionOutcome {
        val fingerprint = buildNonIdempotentFingerprint(pending)
        if (!nonIdempotentGuard.checkAndMark(fingerprint)) {
            return ActionOutcome.Failed(
                "এই কাজটি এইমাত্র একবার চালানো হয়েছে — ডুপ্লিকেট এড়াতে দ্বিতীয়বার পাঠানো হয়নি।"
            )
        }
        return when (pending) {
            is PendingSensitiveAction.PhoneCall -> {
                val uri = Uri.parse("tel:${Uri.encode(pending.phoneNumber)}")
                val useDirectCall = pending.directCall && hasPermission(Manifest.permission.CALL_PHONE)
                val intent = Intent(if (useDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(intent)
                    if (useDirectCall) {
                        ActionOutcome.Executed("${pending.contactName} (${pending.phoneNumber})-কে কল করা হচ্ছে।")
                    } else {
                        ActionOutcome.Executed("${pending.contactName} (${pending.phoneNumber})-এর জন্য ফোন ডায়ালার খোলা হয়েছে।")
                    }
                } catch (_: Exception) {
                    ActionOutcome.Failed("ফোন ডায়ালার খোলা যায়নি।")
                }
            }

            is PendingSensitiveAction.SmsCompose -> {
                launchSmsComposer(pending.recipientName, pending.phoneNumber, pending.messageBody)
            }

            is PendingSensitiveAction.WhatsAppPrepare -> {
                executeWhatsAppPrepare(pending)
            }

            is PendingSensitiveAction.WhatsAppCall -> {
                executeWhatsAppCall(pending)
            }

            is PendingSensitiveAction.LocationShare -> {
                if (pending.viaWhatsApp && pending.whatsappPackageName != null) {
                    executeWhatsAppPrepare(
                        PendingSensitiveAction.WhatsAppPrepare(
                            recipientName = pending.recipientName,
                            phoneNumber = pending.phoneNumber,
                            messageBody = pending.messageBody,
                            packageName = pending.whatsappPackageName,
                            isGroupChat = false,
                            trustedAutoSend = false
                        )
                    )
                } else {
                    launchSmsComposer(pending.recipientName, pending.phoneNumber, pending.messageBody)
                }
            }

            is PendingSensitiveAction.YouTubeUploadDraft -> {
                val studioPkg = "com.google.android.apps.youtube.creator"
                val ytPkg = "com.google.android.youtube"
                val targetPkg = if (isPackageInstalled(studioPkg)) studioPkg else ytPkg
                val launch = context.packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launch != null) {
                    runCatching {
                        context.startActivity(launch)
                        val titleHint = if (pending.videoTitle.isNotBlank()) " প্রস্তাবিত শিরোনাম: \"${pending.videoTitle}\"।" else ""
                        ActionOutcome.Executed("ইউটিউব আপলোডের জন্য খোলা হয়েছে।$titleHint ভিডিও বাছাই ও Publish আপনি নিজে সম্পন্ন করুন।")
                    }.getOrElse {
                        ActionOutcome.Failed("ইউটিউব আপলোড স্ক্রিন খোলা যায়নি।")
                    }
                } else {
                    ActionOutcome.Failed("ইউটিউব বা ইউটিউব স্টুডিও খোলা যায়নি।")
                }
            }

            is PendingSensitiveAction.MediaDelete -> {
                val uri = pending.mediaUri
                if (uri == null) {
                    ActionOutcome.Failed("Delete করার আগে Photo Picker থেকে ছবি বা ভিডিও নির্বাচন করুন।")
                } else {
                    runCatching {
                        val deletedRows = context.contentResolver.delete(uri, null, null)
                        if (deletedRows > 0) {
                            ActionOutcome.Executed("\"${pending.displayName}\" সফলভাবে মুছে ফেলা হয়েছে।")
                        } else {
                            val docDeleted = runCatching {
                                android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
                            }.getOrDefault(false)
                            if (docDeleted) {
                                ActionOutcome.Executed("\"${pending.displayName}\" সফলভাবে মুছে ফেলা হয়েছে।")
                            } else {
                                ActionOutcome.Failed("\"${pending.displayName}\" মুছে ফেলা যায়নি; অনুগ্রহ করে সিস্টেম কনফার্মেশন ব্যবহার করুন।")
                            }
                        }
                    }.getOrElse { err ->
                        ActionOutcome.Failed("\"${pending.displayName}\" মুছে ফেলার জন্য সিস্টেম কনফার্মেশন প্রয়োজন: ${err.localizedMessage ?: "অনুমতি সীমিত"}")
                    }
                }
            }
        }
    }

    private fun launchSmsComposer(recipientName: String, phoneNumber: String, messageBody: String): ActionOutcome {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phoneNumber)}")).apply {
            putExtra("sms_body", messageBody)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome.Executed("$recipientName-এর জন্য SMS অ্যাপ খোলা হয়েছে। পাঠাতে Send ট্যাপ করো।")
        } catch (_: Exception) {
            ActionOutcome.Failed("SMS অ্যাপ খোলা যায়নি।")
        }
    }

    private suspend fun executeWhatsAppPrepare(pending: PendingSensitiveAction.WhatsAppPrepare): ActionOutcome {
        val accessActive = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value

        if (pending.isGroupChat || pending.phoneNumber.isBlank()) {
            val launch = context.packageManager.getLaunchIntentForPackage(pending.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return ActionOutcome.Failed("হোয়াটসঅ্যাপ খোলা যায়নি।")

            return try {
                context.startActivity(launch)
                if (!accessActive) {
                    return ActionOutcome.Executed("হোয়াটসঅ্যাপ খোলা হয়েছে। \"${pending.recipientName}\" স্বয়ংক্রিয়ভাবে খুলতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করো।")
                }
                ScreenEngine.waitForPackageForeground(setOf(pending.packageName), 1800L)
                val openRes = ScreenEngine.searchAndOpenWhatsAppConversation(pending.recipientName)
                if (openRes is ScreenActionResult.Failed) {
                    return ActionOutcome.Failed(openRes.reason)
                }
                if (pending.messageBody.isBlank()) {
                    delay(450L)
                    val uiCheck = ScreenEngine.inspectWhatsAppScreen(pending.recipientName)
                    if (uiCheck.isWhatsAppForeground && uiCheck.headerMatched) {
                        return ActionOutcome.Executed("${uiCheck.detectedHeader}-এর হোয়াটসঅ্যাপ চ্যাট খোলা হয়েছে।")
                    }
                    return ActionOutcome.Executed((openRes as ScreenActionResult.Success).message)
                }
                delay(650L)
                return if (pending.trustedAutoSend) {
                    when (val sendRes = ScreenEngine.sendPreparedWhatsAppMessage(pending.recipientName, pending.messageBody)) {
                        is ScreenActionResult.Success -> ActionOutcome.Executed(sendRes.message)
                        is ScreenActionResult.Failed -> ActionOutcome.Failed(sendRes.reason)
                    }
                } else {
                    val typed = ScreenEngine.typeText(pending.messageBody)
                    when (typed) {
                        is ScreenActionResult.Success -> ActionOutcome.Executed(
                            "\"${pending.recipientName}\"-এর হোয়াটসঅ্যাপ চ্যাট খুলে মেসেজ লেখা হয়েছে। পাঠাতে Send ট্যাপ করো।"
                        )
                        is ScreenActionResult.Failed -> ActionOutcome.Executed(
                            "\"${pending.recipientName}\"-এর হোয়াটসঅ্যাপ খোলা হয়েছে, তবে মেসেজ লেখা যাচাই করা যায়নি: ${typed.reason}"
                        )
                    }
                }
            } catch (_: Exception) {
                ActionOutcome.Failed("হোয়াটসঅ্যাপ খোলা যায়নি।")
            }
        }

        val digitsOnly = pending.phoneNumber.filter { it.isDigit() }
        val baseUrl = if (pending.messageBody.isNotBlank()) {
            val encodedMsg = URLEncoder.encode(pending.messageBody, "UTF-8")
            "https://api.whatsapp.com/send?phone=$digitsOnly&text=$encodedMsg"
        } else {
            "https://api.whatsapp.com/send?phone=$digitsOnly"
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(baseUrl)).apply {
            setPackage(pending.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (pending.messageBody.isBlank()) {
                return ActionOutcome.Executed("${pending.recipientName}-এর হোয়াটসঅ্যাপ চ্যাট খোলা হয়েছে।")
            }
            if (accessActive) {
                delay(1_000L)
                val uiCheck = ScreenEngine.inspectWhatsAppScreen(pending.recipientName)
                if (uiCheck.isWhatsAppForeground && pending.trustedAutoSend) {
                    val sendRes = ScreenEngine.sendPreparedWhatsAppMessage(pending.recipientName, pending.messageBody)
                    return when (sendRes) {
                        is ScreenActionResult.Success -> ActionOutcome.Executed(sendRes.message)
                        is ScreenActionResult.Failed -> ActionOutcome.Failed(sendRes.reason)
                    }
                }
                if (uiCheck.isWhatsAppForeground && uiCheck.headerMatched) {
                    return ActionOutcome.Executed(
                        "${uiCheck.detectedHeader}-এর চ্যাট যাচাই করে \"${pending.messageBody}\" প্রস্তুত করা হয়েছে। পাঠাতে Send ট্যাপ করো।"
                    )
                }
            }
            ActionOutcome.Executed(
                "${pending.recipientName}-এর হোয়াটসঅ্যাপ চ্যাটে \"${pending.messageBody}\" প্রস্তুত করা হয়েছে। পাঠাতে Send ট্যাপ করো।"
            )
        } catch (_: Exception) {
            ActionOutcome.Failed("হোয়াটসঅ্যাপ চ্যাট খোলা যায়নি।")
        }
    }

    private suspend fun executeWhatsAppCall(pending: PendingSensitiveAction.WhatsAppCall): ActionOutcome {
        if (pending.voipDataUri != null) {
            val voipIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(pending.voipDataUri, "vnd.android.cursor.item/vnd.com.whatsapp.voip.call")
                setPackage(pending.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val directSuccess = runCatching {
                context.startActivity(voipIntent)
                true
            }.getOrDefault(false)
            if (directSuccess) {
                return ActionOutcome.Executed("${pending.recipientName}-কে হোয়াটসঅ্যাপ ভয়েস কল শুরু করা হয়েছে।")
            }
        }

        val digitsOnly = pending.phoneNumber.filter { it.isDigit() }
        val chatIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digitsOnly")).apply {
            setPackage(pending.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chatIntent)
            val accessActive = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
            if (accessActive) {
                delay(1_100L)
                val uiCheck = ScreenEngine.inspectWhatsAppScreen(pending.recipientName)
                if (uiCheck.isWhatsAppForeground && uiCheck.headerMatched) {
                    return when (val callRes = ScreenEngine.tapWhatsAppVoiceCall()) {
                        is ScreenActionResult.Success ->
                            ActionOutcome.Executed("${uiCheck.detectedHeader}-এর হোয়াটসঅ্যাপ ভয়েস কল শুরু করা হয়েছে।")
                        is ScreenActionResult.Failed ->
                            ActionOutcome.Failed("${pending.recipientName}-এর চ্যাট খোলা হয়েছে, তবে ${callRes.reason}")
                    }
                }
            }
            ActionOutcome.Executed(
                "${pending.recipientName}-এর হোয়াটসঅ্যাপ চ্যাট খোলা হয়েছে। কল করতে উপরের কল বাটনে ট্যাপ করো।"
            )
        } catch (_: Exception) {
            ActionOutcome.Failed("হোয়াটসঅ্যাপ কল শুরু করা যায়নি।")
        }
    }

    fun readDeviceInfo(): Map<String, Any> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024 * 1024)
        val availRamMb = memInfo.availMem / (1024 * 1024)

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1

        val online = isInternetConnected()
        return mapOf(
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "androidVersion" to Build.VERSION.RELEASE,
            "sdkInt" to Build.VERSION.SDK_INT,
            "totalRamMb" to totalRamMb,
            "availableRamMb" to availRamMb,
            "batteryPercent" to batteryPct,
            "internetConnected" to online,
            "supportedAbis" to Build.SUPPORTED_ABIS.joinToString(", ")
        )
    }

    fun formatDeviceInfoSummary(): String {
        val info = readDeviceInfo()
        return buildString {
            appendLine("ডিভাইস: ${info["manufacturer"]} ${info["model"]}")
            appendLine("অ্যান্ড্রয়েড: ${info["androidVersion"]} (API ${info["sdkInt"]})")
            appendLine("র‍্যাম: ${info["availableRamMb"]} MB খালি / মোট ${info["totalRamMb"]} MB")
            val bat = info["batteryPercent"] as Int
            if (bat >= 0) appendLine("ব্যাটারি: $bat%")
            append("ইন্টারনেট: ${if (info["internetConnected"] == true) "সংযুক্ত আছে" else "অফলাইন"}")
        }
    }

    fun isInternetConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun tryOfflineCommand(input: String, isBengali: Boolean = true): AyraTurnPlan? {
        return matchOfflineCommand(input, isBengali)
    }

    sealed interface AppLaunchResolution {
        data class Matched(val appLabel: String, val packageName: String) : AppLaunchResolution
        data class Ambiguous(val candidates: List<Pair<String, String>>) : AppLaunchResolution
        data class NotFound(val query: String, val canonicalKnownAppMissing: Boolean = false) : AppLaunchResolution
    }

    companion object {
        fun matchOfflineCommand(input: String, @Suppress("UNUSED_PARAMETER") isBengali: Boolean = true): AyraTurnPlan? {
            val lower = input.lowercase().trim()
            val ytSearchQuery = extractYouTubeSearchQuery(input)
            if (ytSearchQuery != null) {
                val reply = if (ytSearchQuery.isBlank()) {
                    "ঠিক আছে, ইউটিউব খুলছি।"
                } else {
                    "ঠিক আছে, ইউটিউবে \"$ytSearchQuery\" সার্চ করছি।"
                }
                return AyraTurnPlan(
                    intent = AyraIntentType.OPEN_YOUTUBE,
                    replyText = reply,
                    responseLanguage = "bn",
                    urlOrQuery = ytSearchQuery,
                    screenTargetText = input
                )
            }

            val hasOpenVerb = "open" in lower || "khulo" in lower || "kholo" in lower ||
                "khule" in lower || "khul" in lower || "launch" in lower ||
                "খোল" in lower || "খুলে" in lower || "খুইল্লা" in lower ||
                "ওপেন" in lower || "চালু" in lower || "নিয়ে যা" in lower ||
                "নিয়ে যা" in lower || "নিয়া যা" in lower || "নিয়া যাও" in lower ||
                "যাও" in lower || "ঢুক" in lower

            return when {
                ("সম্পূর্ণ বন্ধ" in lower || "নিজেকে বন্ধ" in lower || "অফ হয়ে যাও" in lower || "তুমি এখন অফ" in lower ||
                    "shut down" in lower || "shutdown" in lower || "goodnight ayra" in lower ||
                    ("ভালো থেকো" in lower && "অফ" in lower)) ->
                    AyraTurnPlan(AyraIntentType.FULL_SHUTDOWN, "", "bn")

                ("ফ্লোটিং অর্ভ" in lower || "floating orb" in lower || ("অর্ভ" in lower && ("চালু" in lower || "বন্ধ" in lower || "অন" in lower || "অফ" in lower))) ->
                    AyraTurnPlan(AyraIntentType.SELF_SETTING_CONTROL, "ফ্লোটিং অর্ভ সেটিংস পরিবর্তন করছি।", "bn", screenTargetText = input)

                ("আমার সঙ্গে কথা বলো" in lower || "আমার সাথে কথা বলো" in lower ||
                    "listening চালু" in lower || "লিসেনিং চালু" in lower ||
                    "listening বন্ধ" in lower || "লিসেনিং বন্ধ" in lower ||
                    "আবার শোনো" in lower || "কথা শোনা বন্ধ" in lower) ->
                    AyraTurnPlan(AyraIntentType.SELF_SETTING_CONTROL, "ভয়েস লিসেনিং নিয়ন্ত্রণ করছি।", "bn", screenTargetText = input)

                ("নীরব মোড বন্ধ" in lower || "সাইলেন্ট মোড বন্ধ" in lower || "কথা বলো আবার" in lower || "unmute" in lower) ->
                    AyraTurnPlan(AyraIntentType.SILENT_MODE, "নীরব মোড বন্ধ করে ফিরে এসেছি।", "bn", screenTargetText = "off")

                ("চুপ থাকো" in lower || "এখন চুপ" in lower || "নীরব হও" in lower ||
                    "নীরব মোড" in lower || "সাইলেন্ট মোড" in lower ||
                    "silent mode" in lower || "mute mode" in lower) ->
                    AyraTurnPlan(AyraIntentType.SILENT_MODE, "ঠিক আছে, এখন নীরব মোডে যাচ্ছি। প্রয়োজন হলে সরাসরি ডাকবে।", "bn", screenTargetText = "on")

                ("ঘুমিয়ে যাও" in lower || "ঘুমিয়ে যাও" in lower || "ঘুমিয়ে পড়ো" in lower || "ঘুমিয়ে পড়ো" in lower ||
                    "স্লিপ মোড" in lower || "sleep mode" in lower || "pause ayra" in lower || "বিশ্রাম নাও" in lower) ->
                    AyraTurnPlan(AyraIntentType.SLEEP_MODE, "ঠিক আছে, আমি এখন স্লিপ মোডে যাচ্ছি। প্রয়োজন হলে Hey AYRA বলো।", "bn")

                ("আগের কাজ" in lower || "অসমাপ্ত কাজ" in lower || "কাজটা চালিয়ে যাও" in lower ||
                    "কাজটা আবার চালু" in lower || "resume task" in lower || "resume previous" in lower ||
                    "continue previous task" in lower) ->
                    AyraTurnPlan(AyraIntentType.RESUME_PREVIOUS_TASK, "সর্বশেষ অসমাপ্ত কাজ পরীক্ষা করছি।", "bn", screenTargetText = input)

                (("সব model" in lower || "সব মডেল" in lower || "কোন model" in lower || "কোন মডেল" in lower ||
                    "model পরিবর্তন" in lower || "মডেল পরিবর্তন" in lower || "মডেল লিস্ট" in lower ||
                    "model list" in lower || "switch model" in lower || "change model" in lower) &&
                    ("দেখাও" in lower || "পরিবর্তন" in lower || "ব্যবহার" in lower || "switch" in lower ||
                        "change" in lower || "list" in lower || "দাও" in lower || "বলো" in lower)) ->
                    AyraTurnPlan(AyraIntentType.SWITCH_AI_MODEL, "AI মডেল তালিকা ও তথ্য দেখছি।", "bn", urlOrQuery = input, screenTargetText = input)

                ("কাজ বন্ধ" in lower || "কাজটা বন্ধ" in lower || "অটো স্ক্রল বন্ধ" in lower || "স্ক্রল বন্ধ" in lower || "stop task" in lower || "stop scrolling" in lower) ->
                    AyraTurnPlan(AyraIntentType.STOP_TASK, "চলমান অটোমেশন কাজ বন্ধ করছি।", "bn")

                ("ফোনে কী সমস্যা" in lower || "ফোনের সমস্যা" in lower || "সিস্টেম হেলথ" in lower || "সিস্টেম চেক" in lower ||
                    "হেলথ চেক" in lower || "স্ট্যাটাস চেক" in lower || ("কোন এরর আছে" in lower && "অ্যাপ" in lower) ||
                    "ভয়েস কাজ করছে না" in lower || "কথা শুনছ না" in lower || "কী অইছে" in lower || "কি অইছে" in lower ||
                    "সমস্যা কী" in lower || "system health" in lower || "health check" in lower || "diagnose" in lower) ->
                    AyraTurnPlan(
                        AyraIntentType.SYSTEM_HEALTH_CHECK,
                        "ঠিক আছে, তোমার ফোনের প্রয়োজনীয় সিস্টেম স্ট্যাটাস পরীক্ষা করছি।",
                        "bn",
                        screenTargetText = input
                    )

                ("tiktok" in lower || "টিকটক" in lower) &&
                    ("ভিডিও" in lower || "স্ক্রল" in lower || "scroll" in lower || "পরের" in lower || "next" in lower) ->
                    AyraTurnPlan(AyraIntentType.TIKTOK_AUTO_SCROLL, "ঠিক আছে, টিকটক খুলে অটো স্ক্রল চালু করছি।", "bn", urlOrQuery = input)

                ("tiktok" in lower || "টিকটক" in lower || "টিকটকে" in lower || "টিকটকত" in lower) && hasOpenVerb ->
                    AyraTurnPlan(AyraIntentType.OPEN_APP, "ঠিক আছে, টিকটক খুলছি।", "bn", targetAppOrContact = "TikTok")

                ("আবহাওয়া" in lower || "weather" in lower || "তাপমাত্রা" in lower || "বৃষ্টি হবে" in lower) ->
                    AyraTurnPlan(AyraIntentType.WEATHER_INFO, "আবহাওয়ার লাইভ তথ্য দেখছি।", "bn", urlOrQuery = input)

                ("কয়টা বাজে" in lower || "এখন কয়টা" in lower || "সময় কত" in lower || "what time" in lower || "আজকের তারিখ" in lower || "today's date" in lower) ->
                    AyraTurnPlan(AyraIntentType.CURRENT_TIME, "এখনকার সময় দেখছি।", "bn")

                ("আজকের খবর" in lower || "তাজা খবর" in lower || "সর্বশেষ খবর" in lower ||
                    "latest news" in lower || "সংবাদ" in lower ||
                    ("আজকের" in lower && "খবর" in lower) ||
                    ("খবর বলো" in lower || "খবর দাও" in lower || "খবর শোনাও" in lower)) ->
                    AyraTurnPlan(AyraIntentType.NEWS_INFO, "খবর খুঁজে দেখছি।", "bn", urlOrQuery = input)

                ("কল রিসিভ" in lower || "কলটা রিসিভ" in lower || "ফোন ধরো" in lower || "কল ধরো" in lower || "কলটা ধরো" in lower ||
                    "answer call" in lower || "pick up call" in lower) ->
                    AyraTurnPlan(AyraIntentType.ANSWER_CALL, "ফোন কল রিসিভ করার চেষ্টা করছি।", "bn")

                ("সব setting" in lower || "সব সেটিং" in lower || "wake word" in lower || "অ্যাম্বিয়েন্ট" in lower ||
                    "proactive" in lower || "প্রোঅ্যাক্টিভ" in lower || "লো-এন্ড" in lower || "grok" in lower || "gemini" in lower) &&
                    ("দেখাও" in lower || "চালু" in lower || "বন্ধ" in lower || "অন" in lower || "অফ" in lower || "করো" in lower || "set" in lower) ->
                    AyraTurnPlan(AyraIntentType.SELF_SETTING_CONTROL, "সেটিংস সমন্বয় করছি।", "bn", screenTargetText = input)

                ("facebook" in lower || "ফেসবুক" in lower || "ফেসবুকে" in lower) && hasOpenVerb ->
                    AyraTurnPlan(AyraIntentType.OPEN_APP, "ঠিক আছে, ফেসবুক খুলছি।", "bn", targetAppOrContact = "Facebook")

                ("whatsapp" in lower || "হোয়াটসঅ্যাপ" in lower || "হোয়াটসঅ্যাপ" in lower) && hasOpenVerb &&
                    "message" !in lower && "মেসেজ" !in lower && "লিখে" !in lower && "call" !in lower && "কল" !in lower ->
                    AyraTurnPlan(AyraIntentType.OPEN_APP, "ঠিক আছে, হোয়াটসঅ্যাপ খুলছি।", "bn", targetAppOrContact = "WhatsApp")

                "chrome" in lower || "ক্রোম" in lower ||
                    (("browser" in lower || "ব্রাউজার" in lower) && hasOpenVerb) ->
                    AyraTurnPlan(AyraIntentType.OPEN_BROWSER, "ঠিক আছে, ব্রাউজার খুলছি।", "bn")

                ("settings" in lower || "সেটিং" in lower) && hasOpenVerb ->
                    AyraTurnPlan(AyraIntentType.OPEN_SETTINGS, "অ্যান্ড্রয়েড সেটিংস খুলছি।", "bn")

                ("camera" in lower || "ক্যামেরা" in lower) && hasOpenVerb ->
                    AyraTurnPlan(AyraIntentType.OPEN_CAMERA, "ক্যামেরা খুলছি।", "bn")

                ("গ্যালারি" in lower || "gallery" in lower || "photos app" in lower || "ফটোস" in lower) &&
                    (hasOpenVerb || "দেখাও" in lower) ->
                    AyraTurnPlan(AyraIntentType.OPEN_GALLERY, "ঠিক আছে, গ্যালারি খুলছি।", "bn")

                (("ছবি" in lower || "ফটো" in lower || "photo" in lower || "image" in lower) &&
                    ("delete" in lower || "ডিলিট" in lower || "মুছ" in lower || "রিমুভ" in lower)) ||
                    (("ভিডিও" in lower || "video" in lower) &&
                        ("delete" in lower || "ডিলিট" in lower || "মুছ" in lower || "রিমুভ" in lower)) ->
                    AyraTurnPlan(
                        AyraIntentType.DELETE_MEDIA,
                        "নিরাপদভাবে Delete করার আগে নিশ্চিতকরণ নিচ্ছি।",
                        "bn",
                        urlOrQuery = input,
                        screenTargetText = if ("ভিডিও" in lower || "video" in lower) "video" else "photo"
                    )

                ("সাম্প্রতিক ছবি" in lower || "recent photo" in lower || "find photo" in lower ||
                    "ছবি দেখাও" in lower || "ছবিটি খুঁজে" in lower || "ছবি খুঁজে" in lower ||
                    "ফটো খুঁজে" in lower || "শো ফটো" in lower) ->
                    AyraTurnPlan(
                        AyraIntentType.FIND_PHOTO,
                        "গুগল প্লে নীতি মেনে নিরাপদ Photo Picker দিয়ে ছবি দেখাচ্ছি।",
                        "bn",
                        urlOrQuery = input
                    )

                ("সাম্প্রতিক ভিডিও" in lower || "find video" in lower ||
                    "ভিডিও দেখাও" in lower || "ভিডিওটি খুঁজে" in lower || "ভিডিও খুঁজে" in lower) &&
                    "tiktok" !in lower && "টিকটক" !in lower && "youtube" !in lower && "ইউটিউব" !in lower ->
                    AyraTurnPlan(
                        AyraIntentType.FIND_VIDEO,
                        "নিরাপদ Photo Picker দিয়ে ভিডিও দেখাচ্ছি।",
                        "bn",
                        urlOrQuery = input
                    )

                ("স্ক্রিন ক্যাপচার" in lower || "screen capture" in lower || "ক্যাপচার" in lower) &&
                    ("বন্ধ" in lower || "থামা" in lower || "stop" in lower) ->
                    AyraTurnPlan(AyraIntentType.STOP_SCREEN_CAPTURE, "স্ক্রিন ক্যাপচার বন্ধ করছি।", "bn")

                ("পড়া বন্ধ" in lower || "স্ক্রিন পড়া বন্ধ" in lower || "পড়া থামা" in lower || "বলা থামা" in lower ||
                    "stop reading" in lower || "stop speaking" in lower) ->
                    AyraTurnPlan(AyraIntentType.STOP_READING, "স্ক্রিন পড়া বন্ধ করছি।", "bn")

                "স্ক্রিনে কী" in lower || "স্ক্রিন পড়" in lower || "স্ক্রিনটা পড়" in lower || "স্ক্রিনো" in lower ||
                    "এই পেজটা" in lower || "এই পেজে" in lower || "কী কী বাটন" in lower || "বাটন আছে" in lower ||
                    "কোনো error" in lower || "কোন error" in lower || "কোনো এরর" in lower || "নিচে স্ক্রল করে" in lower ||
                    "নিচে আর কী" in lower || "স্ক্রিনে আর কী" in lower || "এখন কী করতে হবে" in lower ||
                    "কী করতে হবে বলো" in lower || "কোন বাটনে" in lower || "read screen" in lower ||
                    "what is on screen" in lower || "what's on screen" in lower || "explain this screen" in lower ||
                    "list buttons" in lower ->
                    AyraTurnPlan(AyraIntentType.READ_SCREEN, "ঠিক আছে, বর্তমান স্ক্রিনটি পরীক্ষা করছি।", "bn", screenTargetText = input)

                (("স্ক্রল" in lower || "scroll" in lower ||
                    "একটু নিচে" in lower || "আরেকটু নিচে" in lower || "নিচে যাও" in lower || "নিচে নামা" in lower ||
                    "একটু উপরে" in lower || "আরেকটু উপরে" in lower || "উপরে যাও" in lower || "উপরে উঠ" in lower) &&
                    ("নিচে" in lower || "নিচ" in lower || "উপর" in lower || "উপরে" in lower || "down" in lower || "up" in lower) &&
                    "tiktok" !in lower && "টিকটক" !in lower) ->
                    AyraTurnPlan(
                        AyraIntentType.SCREEN_SCROLL,
                        if ("উপর" in lower || "up" in lower) "উপরে স্ক্রল করছি।" else "নিচে স্ক্রল করছি।",
                        "bn",
                        screenTargetText = input
                    )

                parseBengaliOrEnglishOrdinal(lower) != null &&
                    ("ভিডিও" in lower || "video" in lower || "গান" in lower || "চালাও" in lower || "play" in lower) ->
                    AyraTurnPlan(
                        intent = AyraIntentType.OPEN_YOUTUBE,
                        replyText = "YouTube-এ নির্দিষ্ট ভিডিও চালু করছি।",
                        responseLanguage = "bn",
                        screenTargetText = input
                    )

                lower == "ব্যাক করো" || lower == "ব্যাক কর" || lower == "পিছনে যাও" ||
                    lower == "পেছনে যাও" || lower == "go back" || lower == "back koro" ->
                    AyraTurnPlan(AyraIntentType.SCREEN_BACK, "পিছনে যাচ্ছি।", "bn")

                "battery" in lower || "ram" in lower || "device info" in lower || "phone info" in lower || "ব্যাটারি" in lower || "র‍্যাম" in lower || "ফোনের তথ্য" in lower ->
                    AyraTurnPlan(AyraIntentType.DEVICE_INFO, "ডিভাইসের তথ্য দেখছি।", "bn")

                "internet" in lower || "wifi" in lower || "online" in lower || "network" in lower || "ইন্টারনেট" in lower || "নেটওয়ার্ক" in lower ->
                    AyraTurnPlan(AyraIntentType.CHECK_CONNECTIVITY, "ইন্টারনেট সংযোগ পরীক্ষা করছি।", "bn")

                lower.startsWith("call ") -> {
                    val target = input.trim().substringAfter(" ").trim()
                    AyraTurnPlan(
                        AyraIntentType.CALL_CONTACT,
                        "$target-কে কল করার জন্য কন্টাক্ট খুঁজছি।",
                        "bn",
                        targetAppOrContact = target
                    )
                }

                lower.startsWith("open ") || lower.startsWith("launch ") -> {
                    val target = input.trim().substringAfter(" ").trim()
                    AyraTurnPlan(
                        AyraIntentType.OPEN_APP,
                        "$target অ্যাপটি খুঁজছি।",
                        "bn",
                        targetAppOrContact = target
                    )
                }

                else -> {
                    val naturalTarget = extractNaturalOpenAppTarget(input)
                    if (naturalTarget.isNotBlank()) {
                        AyraTurnPlan(
                            AyraIntentType.OPEN_APP,
                            "ঠিক আছে, $naturalTarget খুঁজছি।",
                            "bn",
                            targetAppOrContact = naturalTarget
                        )
                    } else {
                        null
                    }
                }
            }
        }

        private val APP_QUERY_STOP_WORDS = listOf(
            "একটু", "প্লিজ", "দয়া করে", "অ্যাপটা", "অ্যাপটি", "অ্যাপ",
            "খুলে দাও", "খুইল্লা দে", "খোলো", "খুলো", "ওপেন করো", "ওপেন",
            "চালু করো", "নিয়ে যাও", "নিয়ে যাও", "নিয়া যাও", "open", "launch", "app"
        )

        fun cleanAppQueryForMatching(raw: String): String {
            var out = raw.lowercase().trim()
            for (stop in APP_QUERY_STOP_WORDS) {
                out = out.replace(stop, " ")
            }
            out = out
                .replace(Regex("(টা|টি|তে|এতে|এ)$"), "")
                .replace(Regex("[।,?!\"']+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return out
        }

        fun resolveCanonicalAppAliases(rawQuery: String): List<String> {
            val clean = cleanAppQueryForMatching(rawQuery)
            if (clean.isBlank()) return emptyList()
            val tokens = clean.split(' ').filter { it.isNotBlank() }.toSet()
            return when {
                "youtube" in tokens || "yt" in tokens || "ইউটিউব" in clean || "ইউটিউবে" in clean || "উটুব" in clean ->
                    listOf("com.google.android.youtube")
                "tiktok" in tokens || "টিকটক" in clean || "টিকটকে" in clean || "টিকটকত" in clean ->
                    listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")
                "facebook" in tokens || "fb" in tokens || "ফেসবুক" in clean || "ফেসবুকে" in clean ->
                    listOf("com.facebook.katana", "com.facebook.lite")
                "instagram" in tokens || "insta" in tokens || "ইনস্টাগ্রাম" in clean || "ইনস্টা" in clean ->
                    listOf("com.instagram.android")
                "whatsapp" in tokens || "wa" in tokens || "হোয়াটসঅ্যাপ" in clean || "হোয়াটসঅ্যাপ" in clean ->
                    listOf("com.whatsapp", "com.whatsapp.w4b")
                "messenger" in tokens || "মেসেঞ্জার" in clean ->
                    listOf("com.facebook.orca", "com.facebook.mlite")
                "telegram" in tokens || "টেলিগ্রাম" in clean ->
                    listOf("org.telegram.messenger", "org.telegram.messenger.web")
                "chrome" in tokens || "ক্রোম" in clean ->
                    listOf("com.android.chrome")
                "gmail" in tokens || "জিমেইল" in clean ->
                    listOf("com.google.android.gm")
                "maps" in tokens || "ম্যাপ" in clean || "ম্যাপস" in clean ->
                    listOf("com.google.android.apps.maps")
                "spotify" in tokens || "স্পটিফাই" in clean ->
                    listOf("com.spotify.music")
                "play store" in clean || "প্লে স্টোর" in clean ->
                    listOf("com.android.vending")
                else -> emptyList()
            }
        }

        fun scoreAppCandidate(query: String, label: String, packageName: String): Int {
            val q = cleanAppQueryForMatching(query)
            if (q.isBlank()) return 0
            val l = label.trim().lowercase()
            val p = packageName.trim().lowercase()
            if (l == q || p == q) return 100

            val labelTokens = l.split(Regex("[^a-z0-9\\u0980-\\u09FF]+")).filter { it.isNotBlank() }
            val queryTokens = q.split(Regex("[^a-z0-9\\u0980-\\u09FF]+")).filter { it.isNotBlank() }
            if (queryTokens.isNotEmpty() && labelTokens.containsAll(queryTokens) && labelTokens.size == queryTokens.size) {
                return 90
            }
            if (queryTokens.size == 1 && queryTokens.first() in labelTokens) {
                return 80
            }
            if (q.length >= 3 && l.startsWith(q)) {
                return 65
            }
            if (q.length >= 4 && l.contains(q)) {
                return 50
            }
            return 0
        }

        fun selectBestLaunchableCandidate(
            query: String,
            candidates: List<Pair<String, String>>
        ): AppLaunchResolution {
            val scored = candidates
                .map { pair -> pair to scoreAppCandidate(query, pair.first, pair.second) }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }

            if (scored.isEmpty()) {
                return AppLaunchResolution.NotFound(query)
            }
            val topScore = scored.first().second
            if (topScore >= 80) {
                val top = scored.first().first
                return AppLaunchResolution.Matched(top.first, top.second)
            }
            val tiedTop = scored.filter { it.second == topScore }.map { it.first }.distinctBy { it.second }
            return if (tiedTop.size == 1) {
                AppLaunchResolution.Matched(tiedTop.first().first, tiedTop.first().second)
            } else {
                AppLaunchResolution.Ambiguous(tiedTop)
            }
        }

        fun extractNaturalOpenAppTarget(rawInput: String): String {
            val trimmed = rawInput.trim()
            val lower = trimmed.lowercase()
            val triggers = listOf(
                "খুলে দাও", "খুইল্লা দে", "ওপেন করো", "চালু করো", "খোলো", "খুলো",
                "নিয়ে যাও", "নিয়ে যাও", "নিয়া যাও", "open koro", "khule dao", "kholo"
            )
            if (triggers.none { it in lower }) return ""
            // Avoid catching screen / health / message / AI chat commands
            if ("স্ক্রিন" in lower || "সেটিং" in lower || "মেসেজ" in lower || "সমস্যা" in lower || "কল" in lower) return ""

            val cleaned = cleanAppQueryForMatching(trimmed)
            return if (cleaned.length in 2..36 && cleaned.split(' ').size <= 3) cleaned else ""
        }

        fun extractYouTubeSearchQuery(rawInput: String): String? {
            val lower = rawInput.lowercase().trim()
            if ("youtube" !in lower && "ইউটিউব" !in lower && "উটুব" !in lower) return null

            val wantsSearch = "search" in lower || "সার্চ" in lower || "খোঁজ" in lower ||
                "খুজ" in lower || "খুঁজ" in lower || "লিখে" in lower || "play" in lower ||
                "শোনাও" in lower || "দেখাও" in lower
            val wantsOpen = "open" in lower || "khulo" in lower || "kholo" in lower || "khule" in lower ||
                "খোল" in lower || "খুলে" in lower || "খুইল্লা" in lower || "ওপেন" in lower ||
                "চালু" in lower || "chalao" in lower || "নিয়ে যা" in lower || "নিয়ে যা" in lower ||
                "নিয়া যা" in lower || "যাও" in lower
            if (!wantsSearch && !wantsOpen) return null
            if (!wantsSearch) return ""

            val trimmed = rawInput.trim()
            val searchPatterns = listOf(
                Regex("(?iu).*?play\\s+(.+?)\\s+(?:on|in)\\s+youtube.*"),
                Regex("(?iu).*?(?:search\\s+for|search|সার্চ\\s*কর(?:ো|ুন)?|খোঁজ\\s*কর(?:ো|ুন)?)\\s+(.+)"),
                Regex("(?iu).*?(?:এবং|করে|করো|করুন|খোলো|খুলে|ওপেন\\s*কর(?:ো|ুন)?)[\\s,।]+(.+?)\\s+(?:লিখে\\s+)?(?:সার্চ|search|খোঁজ|খুঁজে).*"),
                Regex("(?iu).*?(?:youtube(?:\\s+(?:এ|তে|e))?|ইউটিউব(?:ে|এ|তে)?)[\\s,।]+(.+?)\\s+(?:লিখে\\s+)?(?:সার্চ|search|খোঁজ|খুঁজে|দেখাও|শোনাও|চালাও).*")
            )
            for (pattern in searchPatterns) {
                val m = pattern.find(trimmed) ?: continue
                val candidate = cleanExtractedYouTubeCandidate(m.groupValues[1])
                if (candidate.isNotBlank() &&
                    "youtube" !in candidate.lowercase() &&
                    "ইউটিউব" !in candidate.lowercase()
                ) {
                    return candidate
                }
            }
            return ""
        }

        private fun cleanExtractedYouTubeCandidate(raw: String): String {
            var out = raw.trim(' ', '.', ',', '।', '"', '\'')
            out = out.replace(Regex("^(?iu)(?:এ|তে|e|and|এবং|তারপর|দিয়ে|for)\\s+"), "")
            var prev: String
            do {
                prev = out
                out = out.replace(
                    Regex("\\s+(?:please|karo|koro|korun|dao|করো|করুন|লিখে|দাও|করে\\s*দাও)$", RegexOption.IGNORE_CASE),
                    ""
                ).trim(' ', '.', ',', '।', '"', '\'')
            } while (out != prev && out.isNotBlank())

            val noiseOnly = setOf(
                "please", "karo", "koro", "korun", "dao",
                "করো", "করুন", "লিখে", "দাও", "youtube", "ইউটিউব"
            )
            return if (out.lowercase() in noiseOnly) "" else out
        }

        internal fun normalizeDigitsTail(phone: String): String {
            val digits = phone.filter { it.isDigit() }
            return if (digits.length > 10) digits.takeLast(10) else digits
        }

        internal fun disambiguateContacts(query: String, matches: List<ContactMatch>): ContactResolutionResult {
            if (matches.isEmpty()) return ContactResolutionResult.Empty
            if (matches.size == 1) return ContactResolutionResult.Resolved(matches.first())

            val exactNameMatches = matches.filter {
                it.displayName.equals(query.trim(), ignoreCase = true)
            }
            if (exactNameMatches.size == 1) {
                return ContactResolutionResult.Resolved(exactNameMatches.first())
            }
            return ContactResolutionResult.Ambiguous(matches)
        }

        fun parseBengaliOrEnglishOrdinal(rawInput: String): Int? {
            val lower = rawInput.lowercase().trim()
            val numRegex = Regex("(?:(\\d+)|([০-৯]+))\\s*(?:নম্বর|নং|তম|st|nd|rd|th)?")
            val wordMap = mapOf(
                "প্রথম" to 1, "১ম" to 1, "এক নম্বর" to 1, "এক নং" to 1, "first" to 1, "1st" to 1,
                "দ্বিতীয়" to 2, "দ্বিতীয়" to 2, "২য়" to 2, "দুই নম্বর" to 2, "second" to 2, "2nd" to 2,
                "তৃতীয়" to 3, "তৃতীয়" to 3, "৩য়" to 3, "তিন নম্বর" to 3, "third" to 3, "3rd" to 3,
                "চতুর্থ" to 4, "৪র্থ" to 4, "চার নম্বর" to 4, "fourth" to 4, "4th" to 4,
                "পঞ্চম" to 5, "৫ম" to 5, "পাঁচ নম্বর" to 5, "fifth" to 5, "5th" to 5,
                "ষষ্ঠ" to 6, "৬ষ্ঠ" to 6, "ছয় নম্বর" to 6, "ছয় নম্বর" to 6, "sixth" to 6, "6th" to 6,
                "সপ্তম" to 7, "৭ম" to 7, "সাত নম্বর" to 7, "seventh" to 7, "7th" to 7,
                "অষ্টম" to 8, "৮ম" to 8, "আট নম্বর" to 8, "আট নং" to 8, "eighth" to 8, "8th" to 8,
                "নবম" to 9, "৯ম" to 9, "নয় নম্বর" to 9, "নয় নম্বর" to 9, "ninth" to 9, "9th" to 9,
                "দশম" to 10, "১০ম" to 10, "দশ নম্বর" to 10, "tenth" to 10, "10th" to 10
            )
            wordMap.forEach { (k, v) ->
                if (k in lower) return v
            }
            val contextual = Regex("(?:(\\d+|[০-৯]+)\\s*(?:নম্বর|নং|তম|st|nd|rd|th)|number\\s*(\\d+))", RegexOption.IGNORE_CASE)
                .find(lower) ?: return null
            val rawDigits = (contextual.groupValues[1].ifBlank { contextual.groupValues[2] })
                .replace('০', '0').replace('১', '1').replace('২', '2')
                .replace('৩', '3').replace('৪', '4').replace('৫', '5')
                .replace('৬', '6').replace('৭', '7').replace('৮', '8')
                .replace('৯', '9')
            return rawDigits.toIntOrNull()?.takeIf { it in 1..20 }
        }

        private fun extractExplicitPhone(contactOrNumber: String, explicitNumber: String, minDigits: Int = 3): String {
            val cleanedExplicit = explicitNumber.trim()
            if (cleanedExplicit.any { it.isDigit() } && cleanedExplicit.count { it.isDigit() } >= minDigits) {
                return cleanedExplicit
            }
            val cleanedContact = contactOrNumber.trim()
            if (cleanedContact.any { it.isDigit() } &&
                cleanedContact.count { it.isDigit() } >= minDigits &&
                cleanedContact.none { it.isLetter() }
            ) {
                return cleanedContact
            }
            return ""
        }

        fun buildUnclearSpeechReply(): String =
            "দুঃখিত, আমি বুঝতে পারছি না। আরেকবার বলবে?"

        fun buildContactSearchVariants(rawQuery: String): Set<String> {
            val q = rawQuery.trim().lowercase()
            if (q.isBlank()) return emptySet()
            val out = linkedSetOf(q)
            val latin = transliterateBanglaToLatin(q)
            if (latin.length >= 2) {
                out += latin
                out += latin.replace("oo", "u").replace("ee", "i")
                out += latin.replace("sh", "s").replace("bh", "v")
            }
            return out
        }

        fun transliterateBanglaToLatin(input: String): String {
            val map = mapOf(
                'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i", 'উ' to "u", 'ঊ' to "u",
                'এ' to "e", 'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou",
                'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
                'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou", '্' to "",
                'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
                'চ' to "ch", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
                'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
                'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
                'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
                'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
                'স' to "s", 'হ' to "h", 'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y",
                'ং' to "ng", 'ঃ' to "h", 'ঁ' to "n"
            )
            val sb = StringBuilder()
            for (ch in input) {
                val rep = map[ch]
                if (rep != null) {
                    sb.append(rep)
                } else if (ch.isLetterOrDigit() || ch == ' ') {
                    sb.append(ch.lowercaseChar())
                }
            }
            return sb.toString().replace(Regex("\\s+"), " ").trim()
        }

        fun findPhoneticUiAliases(rawQuery: String): List<String> {
            val query = rawQuery.trim()
            if (query.isBlank()) return emptyList()
            val lower = query.lowercase()
            val latin = transliterateBanglaToLatin(lower)
            val aliases = LinkedHashSet<String>()
            aliases += query

            val isNextQuery = lower in setOf("next", "নেক্সট", "নেক্স্ট", "নেকস্ট", "nekst", "পরবর্তী", "এগিয়ে যান", "অগ্রসর", "continue", "কন্টিনিউ") ||
                "next" in lower || "নেক্সট" in lower || "নেক্স্ট" in lower || "nekst" in latin || "next" in latin || "পরবর্তী" in lower
            if (isNextQuery) {
                aliases += listOf("Next", "NEXT", "নেক্সট", "নেক্স্ট", "পরবর্তী", "এগিয়ে যান", "Continue", "অগ্রসর")
            }

            val isSkipQuery = "skip" in lower || "স্কিপ" in lower || "এড়িয়ে" in lower
            if (isSkipQuery) {
                aliases += listOf("Skip", "স্কিপ", "এড়িয়ে যান")
            }

            val isSendQuery = lower == "send" || "সেন্ড" in lower || "পাঠাও" in lower || "পাঠান" in lower
            if (isSendQuery) {
                aliases += listOf("Send", "সেন্ড", "পাঠাও", "পাঠান")
            }

            val isBackQuery = lower == "back" || "ব্যাক" in lower || "পিছনে" in lower || "পেছনে" in lower
            if (isBackQuery) {
                aliases += listOf("Back", "ব্যাক", "পিছনে", "পেছনে")
            }

            return aliases.toList()
        }

        fun phoneticUiTargetsMatch(query: String, candidateLabel: String): Boolean {
            val candLower = candidateLabel.trim().lowercase()
            if (candLower.isBlank()) return false
            val aliases = findPhoneticUiAliases(query)
            return aliases.any { alias ->
                val alLower = alias.lowercase()
                candLower == alLower || candLower.contains(alLower)
            }
        }
    }
}
