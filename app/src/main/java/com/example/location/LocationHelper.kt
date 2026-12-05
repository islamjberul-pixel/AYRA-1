package com.example.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class DeviceLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val provider: String,
    val mapsUrl: String
)

sealed interface LocationFetchResult {
    data class Success(val location: DeviceLocation) : LocationFetchResult
    data class MissingPermission(val permission: String, val reason: String) : LocationFetchResult
    data class Unavailable(val reason: String) : LocationFetchResult
}

class LocationHelper(private val context: Context) {

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(): LocationFetchResult = withContext(Dispatchers.Main) {
        if (!hasLocationPermission()) {
            return@withContext LocationFetchResult.MissingPermission(
                permission = Manifest.permission.ACCESS_FINE_LOCATION,
                reason = "তোমার বর্তমান লোকেশন পেতে লোকেশন অনুমতি প্রয়োজন।"
            )
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext LocationFetchResult.Unavailable("এই ডিভাইসে লোকেশন সেবা পাওয়া যায়নি।")

        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val networkEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        if (!gpsEnabled && !networkEnabled) {
            return@withContext LocationFetchResult.Unavailable(
                "ফোনের লোকেশন (GPS) বন্ধ আছে। সেটিংস থেকে লোকেশন চালু করে আবার চেষ্টা করো।"
            )
        }

        val chosenProvider = if (gpsEnabled) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        val liveLocation = withTimeoutOrNull(8_000L) {
            requestSingleLocation(lm, chosenProvider)
        } ?: if (gpsEnabled && networkEnabled) {
            withTimeoutOrNull(4_000L) {
                requestSingleLocation(lm, LocationManager.NETWORK_PROVIDER)
            }
        } else {
            null
        }

        val best = liveLocation ?: getRecentLastKnownLocation(lm)
        if (best == null) {
            return@withContext LocationFetchResult.Unavailable(
                "এই মুহূর্তে লাইভ লোকেশন পাওয়া যায়নি। জানালার পাশে গিয়ে আবার চেষ্টা করো।"
            )
        }

        LocationFetchResult.Success(best.toDeviceLocation())
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleLocation(
        lm: LocationManager,
        provider: String
    ): Location? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                lm.getCurrentLocation(
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context)
                ) { location ->
                    if (cont.isActive) cont.resume(location)
                }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    runCatching { lm.removeUpdates(this) }
                    if (cont.isActive) cont.resume(location)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            cont.invokeOnCancellation {
                runCatching { lm.removeUpdates(listener) }
            }
            runCatching {
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun getRecentLastKnownLocation(lm: LocationManager): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        val candidates = providers.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }
        val fiveMinutesAgo = System.currentTimeMillis() - 5 * 60_000L
        return candidates
            .filter { it.time >= fiveMinutesAgo }
            .maxByOrNull { it.time }
            ?: candidates.maxByOrNull { it.time }
    }

    companion object {
        fun buildMapsUrl(latitude: Double, longitude: Double): String {
            val latStr = String.format(Locale.US, "%.6f", latitude)
            val lngStr = String.format(Locale.US, "%.6f", longitude)
            return "https://maps.google.com/?q=$latStr,$lngStr"
        }

        private fun Location.toDeviceLocation(): DeviceLocation {
            return DeviceLocation(
                latitude = latitude,
                longitude = longitude,
                accuracyMeters = accuracy,
                provider = provider ?: "location",
                mapsUrl = buildMapsUrl(latitude, longitude)
            )
        }
    }
}
