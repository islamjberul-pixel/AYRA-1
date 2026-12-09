package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "NetworkResilience"
private const val CACHE_TTL_MS = 5 * 60 * 1000L

data class NetworkDiagnostic(
    val hasActiveTransport: Boolean,
    val hasInternetCapability: Boolean,
    val isValidated: Boolean,
    val summaryBn: String
) {
    val canAttemptNetwork: Boolean get() = hasActiveTransport && hasInternetCapability
}

/**
 * Shared networking helpers for AI API clients:
 * - Pre-flight ConnectivityManager validation (detects offline Wi-Fi/Data before blaming API keys)
 * - System DNS with automatic DNS-over-HTTPS (8.8.8.8 / 1.1.1.1 by direct IP) fallback on UnknownHostException
 * - Whitespace-safe API key scrubbing and strict HTTPS base URL validation
 */
object NetworkResilience {

    private val sharedConnectionPool = ConnectionPool(6, 3, TimeUnit.MINUTES)
    private val sharedResilientDns: Dns by lazy { ResilientDns() }

    suspend fun <T> executeCancellableCall(
        client: OkHttpClient,
        request: Request,
        block: suspend (Response) -> T
    ): T = coroutineScope {
        val call: Call = client.newCall(request)
        val cancellationWatcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                runCatching { call.cancel() }
                throw ce
            }
        }
        try {
            call.execute().use { resp ->
                block(resp)
            }
        } finally {
            cancellationWatcher.cancel()
        }
    }

    fun cleanApiKey(raw: String?): String =
        raw.orEmpty().filterNot { it.isWhitespace() || it.isISOControl() }

    fun validateHttpsBaseUrl(rawUrl: String): Result<String> {
        val cleaned = rawUrl.trim().trimEnd('/')
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("API Base URL ফাঁকা রাখা যাবে না।"))
        }
        if (!cleaned.startsWith("https://", ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException("নিরাপত্তার জন্য শুধুমাত্র https:// Base URL ব্যবহার করুন।")
            )
        }
        val uri = runCatching { java.net.URI(cleaned) }.getOrNull()
        val host = uri?.host?.trim().orEmpty()
        if (host.isBlank() || "." !in host) {
            return Result.failure(IllegalArgumentException("সঠিক API Base URL দিন (যেমন https://api.openai.com/v1)।"))
        }
        return Result.success(cleaned)
    }

    fun inspectConnectivity(context: Context?): NetworkDiagnostic {
        if (context == null) {
            return NetworkDiagnostic(
                hasActiveTransport = true,
                hasInternetCapability = true,
                isValidated = true,
                summaryBn = "নেটওয়ার্ক প্রস্তুত"
            )
        }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkDiagnostic(true, true, true, "নেটওয়ার্ক প্রস্তুত")

        val active = cm.activeNetwork ?: return NetworkDiagnostic(
            hasActiveTransport = false,
            hasInternetCapability = false,
            isValidated = false,
            summaryBn = "ডিভাইসে ইন্টারনেট সংযোগ নেই (Wi-Fi বা Mobile Data চালু করুন)।"
        )
        val caps = cm.getNetworkCapabilities(active) ?: return NetworkDiagnostic(
            hasActiveTransport = false,
            hasInternetCapability = false,
            isValidated = false,
            summaryBn = "নেটওয়ার্ক ক্যাপাবিলিটি পাওয়া যায়নি।"
        )

        val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        val summary = when {
            !hasTransport || !hasInternet -> "ডিভাইস অফলাইনে আছে (Wi-Fi বা Mobile Data-তে ইন্টারনেট সংযোগ নেই)।"
            !validated -> "Wi-Fi/ডাটা যুক্ত আছে কিন্তু ইন্টারনেট যাচাই হয়নি (Captive Portal বা DNS সমস্যা হতে পারে)।"
            else -> "ইন্টারনেট সংযুক্ত"
        }
        return NetworkDiagnostic(
            hasActiveTransport = hasTransport,
            hasInternetCapability = hasInternet,
            isValidated = validated,
            summaryBn = summary
        )
    }

    fun buildResilientOkHttpClient(
        connectTimeoutSec: Long = 15L,
        readTimeoutSec: Long = 40L,
        writeTimeoutSec: Long = 20L
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .dns(sharedResilientDns)
            .connectionPool(sharedConnectionPool)
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun classifyNetworkException(
        context: Context?,
        e: Throwable,
        hostLabel: String
    ): String {
        if (e is UnknownHostException || "Unable to resolve host" in (e.message ?: "")) {
            val diag = inspectConnectivity(context)
            return if (!diag.canAttemptNetwork || !diag.isValidated) {
                "${diag.summaryBn} ($hostLabel-এ DNS সমাধান করা যায়নি।)"
            } else {
                "$hostLabel-এর DNS ঠিকানা পাওয়া যায়নি। নেটওয়ার্ক/Private DNS বা VPN পরীক্ষা করে আবার চেষ্টা করুন।"
            }
        }
        val msg = e.localizedMessage.orEmpty()
        return when {
            "timed out" in msg.lowercase() || "timeout" in msg.lowercase() ->
                "$hostLabel সার্ভার থেকে সাড়া পেতে সময় বেশি লেগেছে (Timeout)।"
            "ssl" in msg.lowercase() || "handshake" in msg.lowercase() ->
                "$hostLabel-এর সাথে নিরাপদ HTTPS সংযোগ ব্যর্থ হয়েছে (ডিভাইসের তারিখ/সময় পরীক্ষা করুন)।"
            else -> msg.ifBlank { "নেটওয়ার্ক সংযোগ ত্রুটি" }
        }
    }
}

/**
 * Uses standard Android System DNS first; if ISP/Android DNS throws UnknownHostException,
 * resolves A/AAAA records directly over HTTPS to 8.8.8.8 / 1.1.1.1 without needing system DNS.
 */
class ResilientDns : Dns {
    private data class CachedEntry(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim()
        try {
            val systemResults = Dns.SYSTEM.lookup(cleanHost)
            if (systemResults.isNotEmpty()) {
                cache[cleanHost] = CachedEntry(systemResults, System.currentTimeMillis() + CACHE_TTL_MS)
                return systemResults
            }
        } catch (sysErr: UnknownHostException) {
            val now = System.currentTimeMillis()
            cache[cleanHost]?.takeIf { it.expiresAtMs > now && it.addresses.isNotEmpty() }?.let { cached ->
                return cached.addresses
            }

            // DoH fallback via direct IPv4 endpoints (bypasses broken device/ISP DNS)
            val dohResolved = resolveViaDohIp(cleanHost)
            if (dohResolved.isNotEmpty()) {
                cache[cleanHost] = CachedEntry(dohResolved, now + CACHE_TTL_MS)
                Log.i(TAG, "Resolved $cleanHost via DoH fallback (${dohResolved.size} address)")
                return dohResolved
            }
            throw sysErr
        }
        throw UnknownHostException("Unable to resolve host \"$cleanHost\"")
    }

    private fun resolveViaDohIp(hostname: String): List<InetAddress> {
        val encoded = runCatching { URLEncoder.encode(hostname, "UTF-8") }.getOrNull() ?: return emptyList()
        val endpoints = listOf(
            "https://8.8.8.8/resolve?name=$encoded&type=A",
            "https://1.1.1.1/dns-query?name=$encoded&type=A"
        )
        for (url in endpoints) {
            val resolved = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .addHeader("Accept", "application/dns-json")
                    .get()
                    .build()
                dohClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val body = resp.body?.string().orEmpty()
                    parseDnsJsonAnswer(body)
                }
            }.getOrDefault(emptyList())
            if (resolved.isNotEmpty()) return resolved
        }
        return emptyList()
    }

    companion object {
        internal fun parseDnsJsonAnswer(rawJson: String): List<InetAddress> {
            if (rawJson.isBlank()) return emptyList()
            return runCatching {
                val root = JSONObject(rawJson)
                val answers = root.optJSONArray("Answer") ?: return emptyList()
                buildList {
                    for (i in 0 until answers.length()) {
                        val obj = answers.optJSONObject(i) ?: continue
                        val type = obj.optInt("type", -1)
                        val data = obj.optString("data").trim()
                        if ((type == 1 || type == 28) && data.isNotBlank()) {
                            runCatching { InetAddress.getByName(data) }.getOrNull()?.let { add(it) }
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
