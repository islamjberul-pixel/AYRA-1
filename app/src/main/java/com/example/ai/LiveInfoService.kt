package com.example.ai

import com.example.data.repository.AyraSettings
import com.example.location.LocationFetchResult
import com.example.location.LocationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

sealed interface LiveWeatherResult {
    data class Success(val bengaliSummary: String, val locationLabel: String) : LiveWeatherResult
    data class Error(val bengaliMessage: String) : LiveWeatherResult
}

sealed interface LiveNewsResult {
    data class Success(val bengaliSummary: String) : LiveNewsResult
    data class FallbackBrowser(val bengaliMessage: String, val browserUrl: String) : LiveNewsResult
}

class LiveInfoService(
    private val locationHelper: LocationHelper,
    private val webSearchService: WebSearchService
) {

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(2, 2, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    fun getCurrentLocalTimeBengali(): String {
        val now = Date()
        val timeZone = TimeZone.getDefault()
        val timeFmt = SimpleDateFormat("hh:mm a", Locale.US).apply { this.timeZone = timeZone }
        val dateFmt = SimpleDateFormat("dd MMMM yyyy", Locale("bn", "BD")).apply { this.timeZone = timeZone }
        val dayFmt = SimpleDateFormat("EEEE", Locale("bn", "BD")).apply { this.timeZone = timeZone }
        return "এখন সময় ${timeFmt.format(now)}। আজ ${dayFmt.format(now)}, ${dateFmt.format(now)}।"
    }

    suspend fun fetchLiveWeather(rawQuery: String): LiveWeatherResult = withContext(Dispatchers.IO) {
        val explicitCity = extractCityFromWeatherQuery(rawQuery)
        var lat: Double? = null
        var lon: Double? = null
        var label = ""

        if (explicitCity.isNotBlank()) {
            val geo = geocodeCity(explicitCity)
            if (geo != null) {
                lat = geo.first
                lon = geo.second
                label = geo.third
            }
        }

        if (lat == null || lon == null) {
            when (val loc = locationHelper.fetchCurrentLocation()) {
                is LocationFetchResult.Success -> {
                    lat = loc.location.latitude
                    lon = loc.location.longitude
                    label = "তোমার বর্তমান অবস্থান"
                }
                else -> {
                    val dhakaGeo = geocodeCity("Dhaka")
                    if (dhakaGeo != null) {
                        lat = dhakaGeo.first
                        lon = dhakaGeo.second
                        label = dhakaGeo.third
                    } else {
                        lat = 23.8103
                        lon = 90.4125
                        label = "ঢাকা"
                    }
                }
            }
        }

        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=1"

        return@withContext try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || body.isBlank()) {
                    return@withContext LiveWeatherResult.Error(
                        "এই মুহূর্তে লাইভ আবহাওয়ার তথ্য আনা যায়নি (HTTP ${resp.code})।"
                    )
                }
                val summary = formatOpenMeteoWeatherBn(body, label)
                if (summary != null) {
                    LiveWeatherResult.Success(summary, label)
                } else {
                    LiveWeatherResult.Error("আবহাওয়ার ডেটা সঠিকভাবে পড়া যায়নি।")
                }
            }
        } catch (_: Exception) {
            LiveWeatherResult.Error("ইন্টারনেট না থাকায় লাইভ আবহাওয়া জানা যাচ্ছে না।")
        }
    }

    suspend fun fetchLiveNews(rawQuery: String, settings: AyraSettings): LiveNewsResult {
        val cleanQuery = rawQuery.trim().ifBlank { "Bangladesh latest news" }
        return when (val searchRes = webSearchService.search(cleanQuery, settings)) {
            is WebSearchResult.Success -> {
                val top = searchRes.hits.take(4).joinToString("\n") { hit ->
                    "• ${hit.title} — ${hit.snippet}"
                }
                LiveNewsResult.Success("সর্বশেষ সংবাদ ও তথ্য:\n$top")
            }
            is WebSearchResult.NotConfigured -> {
                LiveNewsResult.FallbackBrowser(
                    bengaliMessage = "সরাসরি লাইভ নিউজ API সেট করা নেই, তাই বানিয়ে কোনো খবর বলছি না। নিচের বাটন থেকে Google News-এ সর্বশেষ বাংলা খবর দেখতে পারো।",
                    browserUrl = "https://news.google.com/?hl=bn&gl=BD&ceid=BD:bn"
                )
            }
            is WebSearchResult.Error -> {
                LiveNewsResult.FallbackBrowser(
                    bengaliMessage = "সংবাদ সার্ভার থেকে তথ্য আনা যায়নি। চাইলে নিচের বাটন থেকে ব্রাউজারে খবর দেখতে পারো।",
                    browserUrl = "https://news.google.com/?hl=bn&gl=BD&ceid=BD:bn"
                )
            }
        }
    }

    private fun geocodeCity(city: String): Triple<Double, Double, String>? {
        val encoded = URLEncoder.encode(city.trim(), "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
        return runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                parseGeocodingFirstResult(body)
            }
        }.getOrNull()
    }

    companion object {
        fun extractCityFromWeatherQuery(query: String): String {
            val lower = query.lowercase()
            val knownMap = mapOf(
                "ঢাকা" to "Dhaka", "dhaka" to "Dhaka",
                "চট্টগ্রাম" to "Chattogram", "chittagong" to "Chattogram", "chattogram" to "Chattogram",
                "সিলেট" to "Sylhet", "sylhet" to "Sylhet",
                "রাজশাহী" to "Rajshahi", "rajshahi" to "Rajshahi",
                "খুলনা" to "Khulna", "khulna" to "Khulna",
                "বরিশাল" to "Barishal", "barishal" to "Barishal",
                "রংপুর" to "Rangpur", "rangpur" to "Rangpur",
                "ময়মনসিংহ" to "Mymensingh", "mymensingh" to "Mymensingh",
                "কক্সবাজার" to "Cox's Bazar", "cox's bazar" to "Cox's Bazar",
                "কলকাতা" to "Kolkata", "kolkata" to "Kolkata",
                "লন্ডন" to "London", "london" to "London"
            )
            knownMap.entries.firstOrNull { it.key in lower }?.let { return it.value }
            val regex = Regex("(?i)\\b(?:in|of|for)\\s+([A-Za-z][A-Za-z\\s]{2,24})")
            val found = regex.find(query)?.groupValues?.getOrNull(1)?.trim()
            return found?.takeIf { it.lowercase() !in setOf("today", "tomorrow", "now") }.orEmpty()
        }

        fun parseGeocodingFirstResult(rawJson: String): Triple<Double, Double, String>? {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("results") ?: return null
                if (arr.length() == 0) return null
                val obj = arr.getJSONObject(0)
                val lat = obj.getDouble("latitude")
                val lon = obj.getDouble("longitude")
                val name = obj.optString("name", "নির্বাচিত স্থান")
                Triple(lat, lon, name)
            }.getOrNull()
        }

        fun formatOpenMeteoWeatherBn(rawJson: String, locationLabel: String): String? {
            return runCatching {
                val root = JSONObject(rawJson)
                val current = root.optJSONObject("current") ?: return null
                val temp = current.optDouble("temperature_2m", Double.NaN)
                if (temp.isNaN()) return null
                val feelsLike = current.optDouble("apparent_temperature", temp)
                val humidity = current.optInt("relative_humidity_2m", -1)
                val wmo = current.optInt("weather_code", -1)
                val wind = current.optDouble("wind_speed_10m", Double.NaN)

                val daily = root.optJSONObject("daily")
                val rainProb = daily?.optJSONArray("precipitation_probability_max")?.optInt(0, -1) ?: -1
                val maxTemp = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, Double.NaN) ?: Double.NaN
                val minTemp = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, Double.NaN) ?: Double.NaN

                val desc = describeWmoCodeBn(wmo)
                buildString {
                    append("$locationLabel-এর বর্তমান তাপমাত্রা ${temp.roundToInt()}°C (অনুভূত ${feelsLike.roundToInt()}°C), আবহাওয়া $desc।")
                    if (humidity >= 0) append(" বাতাসে আর্দ্রতা $humidity%।")
                    if (!wind.isNaN()) append(" বাতাসের গতি ${wind.roundToInt()} কিমি/ঘণ্টা।")
                    if (!maxTemp.isNaN() && !minTemp.isNaN()) {
                        append(" আজ সর্বোচ্চ ${maxTemp.roundToInt()}°C ও সর্বনিম্ন ${minTemp.roundToInt()}°C।")
                    }
                    if (rainProb >= 0) append(" বৃষ্টির সম্ভাবনা $rainProb%।")
                }.trim()
            }.getOrNull()
        }

        fun describeWmoCodeBn(code: Int): String = when (code) {
            0 -> "পরিষ্কার আকাশ"
            1, 2 -> "আংশিক মেঘলা"
            3 -> "মেঘলা"
            45, 48 -> "কুয়াশাচ্ছন্ন"
            51, 53, 55 -> "গুঁড়ি গুঁড়ি বৃষ্টি"
            61, 63, 65 -> "বৃষ্টি"
            80, 81, 82 -> "দমকা বৃষ্টি"
            95, 96, 99 -> "বজ্রসহ বৃষ্টি"
            else -> "স্বাভাবিক"
        }
    }
}
