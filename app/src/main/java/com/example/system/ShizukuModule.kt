package com.example.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

enum class ShizukuStatus(val labelBn: String) {
    DISABLED_BY_USER("ঐচ্ছিক মডিউল বন্ধ"),
    UNAVAILABLE("Shizuku ইনস্টল নেই"),
    NOT_RUNNING("Shizuku চালু নয়"),
    PERMISSION_REQUIRED("Shizuku অনুমতি প্রয়োজন"),
    READY("Shizuku প্রস্তুত")
}

data class ShizukuDiagnosticsState(
    val status: ShizukuStatus,
    val packageInstalled: Boolean,
    val binderAlive: Boolean,
    val permissionGranted: Boolean,
    val enabledByUser: Boolean,
    val detailBn: String
)

/**
 * Optional, zero-crash Shizuku integration module.
 * - Never crashes if `moe.shizuku.privileged.api` is absent.
 * - Never forces the user to install Shizuku or run ADB commands.
 * - Gracefully falls back to standard Android Accessibility & Intent APIs when unavailable.
 */
class ShizukuModule(private val context: Context) {

    fun isShizukuPackageInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_MANAGER_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun probeStatus(shizukuEnabledByUser: Boolean): ShizukuDiagnosticsState {
        if (!shizukuEnabledByUser) {
            return ShizukuDiagnosticsState(
                status = ShizukuStatus.DISABLED_BY_USER,
                packageInstalled = isShizukuPackageInstalled(),
                binderAlive = false,
                permissionGranted = false,
                enabledByUser = false,
                detailBn = "ঐচ্ছিক Shizuku মডিউল সেটিংস থেকে বন্ধ আছে; সাধারণ Accessibility ও Android API স্বাভাবিকভাবে চলছে।"
            )
        }

        val installed = isShizukuPackageInstalled()
        if (!installed) {
            return ShizukuDiagnosticsState(
                status = ShizukuStatus.UNAVAILABLE,
                packageInstalled = false,
                binderAlive = false,
                permissionGranted = false,
                enabledByUser = true,
                detailBn = "এই ফোনে Shizuku ইনস্টল নেই (সম্পূর্ণ ঐচ্ছিক) — AYRA স্বাভাবিক Accessibility ও Android API ব্যবহার করছে।"
            )
        }

        val binderAlive = probeReflectionBinderAlive()
        if (!binderAlive) {
            return ShizukuDiagnosticsState(
                status = ShizukuStatus.NOT_RUNNING,
                packageInstalled = true,
                binderAlive = false,
                permissionGranted = false,
                enabledByUser = true,
                detailBn = "Shizuku অ্যাপ পাওয়া গেছে, তবে এই মুহূর্তে এর সার্ভিস চালু নয়। সাধারণ মোডে কাজ চলছে।"
            )
        }

        val permGranted = probeReflectionPermissionGranted()
        if (!permGranted) {
            return ShizukuDiagnosticsState(
                status = ShizukuStatus.PERMISSION_REQUIRED,
                packageInstalled = true,
                binderAlive = true,
                permissionGranted = false,
                enabledByUser = true,
                detailBn = "Shizuku চালু আছে, কিন্তু AYRA AI-কে অনুমতি দেওয়া হয়নি।"
            )
        }

        return ShizukuDiagnosticsState(
            status = ShizukuStatus.READY,
            packageInstalled = true,
            binderAlive = true,
            permissionGranted = true,
            enabledByUser = true,
            detailBn = "ঐচ্ছিক Shizuku সংযোগ প্রস্তুত।"
        )
    }

    fun canUsePrivilegedFallback(shizukuEnabledByUser: Boolean): Boolean {
        return probeStatus(shizukuEnabledByUser).status == ShizukuStatus.READY
    }

    fun buildOpenShizukuAppIntent(): Intent? {
        if (!isShizukuPackageInstalled()) return null
        return context.packageManager.getLaunchIntentForPackage(SHIZUKU_MANAGER_PACKAGE)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun probeReflectionBinderAlive(): Boolean {
        return runCatching {
            val clazz = Class.forName(SHIZUKU_API_CLASS)
            val method = clazz.getMethod("pingBinder")
            (method.invoke(null) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun probeReflectionPermissionGranted(): Boolean {
        return runCatching {
            val clazz = Class.forName(SHIZUKU_API_CLASS)
            val method = clazz.getMethod("checkSelfPermission")
            (method.invoke(null) as? Int) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    companion object {
        const val SHIZUKU_MANAGER_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_API_CLASS = "rikka.shizuku.Shizuku"
    }
}
