package com.example.action

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

data class CallControlCapabilities(
    val hasCallPhonePermission: Boolean,
    val hasAnswerCallsPermission: Boolean,
    val hasReadPhoneStatePermission: Boolean,
    val supportsAcceptRingingCallApi: Boolean,
    val cellularAiAudioInjectionSupported: Boolean,
    val cellularAiAudioLimitationReason: String
)

sealed interface IncomingCallActionResult {
    data class Answered(val message: String) : IncomingCallActionResult
    data class MissingPermission(val permission: String, val reason: String) : IncomingCallActionResult
    data class Failed(val reason: String) : IncomingCallActionResult
}

class CallControlManager(private val context: Context) {

    fun probeCapabilities(): CallControlCapabilities {
        val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val hasAnswer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        val hasPhoneState = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

        return CallControlCapabilities(
            hasCallPhonePermission = hasCall,
            hasAnswerCallsPermission = hasAnswer,
            hasReadPhoneStatePermission = hasPhoneState,
            supportsAcceptRingingCallApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            cellularAiAudioInjectionSupported = false,
            cellularAiAudioLimitationReason = "অ্যান্ড্রয়েড নিরাপত্তা নীতির কারণে সাধারণ তৃতীয়-পক্ষ অ্যাপ সরাসরি মোবাইল কলের ইন-কল অডিও লাইনে AI-এর কথা পাঠাতে পারে না। তবে কল রিসিভ করার আগে বা কল করার সময় AYRA মেসেজ পাঠানো বা মনে করিয়ে দিতে পারে।"
        )
    }

    @SuppressLint("MissingPermission")
    fun answerIncomingCall(): IncomingCallActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return IncomingCallActionResult.Failed(
                "এই অ্যান্ড্রয়েড সংস্করণে (API ${Build.VERSION.SDK_INT}) ভয়েস দিয়ে কল রিসিভ API সমর্থিত নয়।"
            )
        }
        val hasAnswer = ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasAnswer) {
            return IncomingCallActionResult.MissingPermission(
                permission = Manifest.permission.ANSWER_PHONE_CALLS,
                reason = "কল রিসিভ করতে 'ফোন কল উত্তর' (ANSWER_PHONE_CALLS) অনুমতি প্রয়োজন।"
            )
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return IncomingCallActionResult.Failed("ফোনের টেলিকম সার্ভিস পাওয়া যায়নি।")

        return try {
            @Suppress("DEPRECATION")
            tm.acceptRingingCall()
            IncomingCallActionResult.Answered("আগত ফোন কল রিসিভ করার নির্দেশ পাঠানো হয়েছে।")
        } catch (se: SecurityException) {
            IncomingCallActionResult.MissingPermission(
                permission = Manifest.permission.ANSWER_PHONE_CALLS,
                reason = "কল রিসিভ করার অনুমতি পাওয়া যায়নি: ${se.localizedMessage ?: "অনুমতি দিন"}"
            )
        } catch (e: Exception) {
            IncomingCallActionResult.Failed(
                "এই মুহূর্তে কোনো ইনকামিং কল রিং হচ্ছে না বা সিস্টেম রিসিভ করতে দেয়নি।"
            )
        }
    }
}
