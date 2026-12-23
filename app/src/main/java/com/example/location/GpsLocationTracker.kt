package com.example.location

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class GeoFix(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val hasRealFix: Boolean = false,
)

/**
 * Tracks real-world player GPS coordinates using FusedLocationProviderClient with automatic
 * fallback to Android LocationManager (GPS + Network).
 */
class GpsLocationTracker(context: Context) {

    private val appContext = context.applicationContext
    private val fusedClient = LocationServices.getFusedLocationProviderClient(appContext)
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val _location = MutableStateFlow(GeoFix())
    val location: StateFlow<GeoFix> = _location.asStateFlow()

    private var isStarted = false

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { updateLocation(it) }
        }
    }

    private val nativeListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            updateLocation(location)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isStarted || !hasLocationPermission()) return
        isStarted = true

        // 1. Seed quickly from last known location (Play Services + native LocationManager)
        try {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) updateLocation(loc)
            }
        } catch (_: Throwable) {
        }

        try {
            val bestLast = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { provider ->
                    runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
                }
                .minByOrNull { it.accuracy }
            if (bestLast != null) updateLocation(bestLast)
        } catch (_: Throwable) {
        }

        // 2. High-accuracy fused updates (1.5s interval, 1m displacement)
        try {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1500L)
                .setMinUpdateIntervalMillis(800L)
                .setMinUpdateDistanceMeters(1f)
                .build()
            fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
        } catch (_: Throwable) {
            // Fall through to native LocationManager
        }

        // 3. Also listen directly to GPS/Network providers for reliability on non-GMS devices
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1500L,
                    1f,
                    nativeListener,
                    Looper.getMainLooper(),
                )
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    2500L,
                    2f,
                    nativeListener,
                    Looper.getMainLooper(),
                )
            }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        try {
            fusedClient.removeLocationUpdates(fusedCallback)
        } catch (_: Throwable) {
        }
        try {
            locationManager.removeUpdates(nativeListener)
        } catch (_: Throwable) {
        }
    }

    private fun updateLocation(loc: Location) {
        val current = _location.value
        // Ignore obviously worse stale updates unless we have no fix yet
        if (!current.hasRealFix || loc.accuracy <= current.accuracyMeters + 25f || loc.accuracy <= 25f) {
            _location.value = GeoFix(
                latitude = loc.latitude,
                longitude = loc.longitude,
                accuracyMeters = loc.accuracy,
                hasRealFix = true,
            )
        }
    }

    companion object {
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        /**
         * Returns distance in meters between two GPS coordinates using Android Location.distanceBetween.
         */
        fun distanceMeters(
            fromLat: Double,
            fromLon: Double,
            toLat: Double,
            toLon: Double,
        ): Float {
            val locA = Location("a").apply {
                latitude = fromLat
                longitude = fromLon
            }
            val locB = Location("b").apply {
                latitude = toLat
                longitude = toLon
            }
            return locA.distanceTo(locB)
        }

        /**
         * Returns true compass bearing (0..360°) from (fromLat, fromLon) to (toLat, toLon).
         */
        fun bearingDegrees(
            fromLat: Double,
            fromLon: Double,
            toLat: Double,
            toLon: Double,
        ): Float {
            val locA = Location("a").apply {
                latitude = fromLat
                longitude = fromLon
            }
            val locB = Location("b").apply {
                latitude = toLat
                longitude = toLon
            }
            val raw = locA.bearingTo(locB)
            return if (raw < 0f) raw + 360f else raw
        }

        /**
         * Pure spherical forward projection computing destination (lat, lon) given origin,
         * true compass bearing (0..360°), and distance in meters.
         */
        fun offsetLatLon(
            originLat: Double,
            originLon: Double,
            bearingDeg: Double,
            distanceMeters: Double,
        ): Pair<Double, Double> {
            val angDist = distanceMeters / EARTH_RADIUS_METERS
            val brng = bearingDeg * PI / 180.0
            val lat1 = originLat * PI / 180.0
            val lon1 = originLon * PI / 180.0

            val sinLat2 = sin(lat1) * cos(angDist) + cos(lat1) * sin(angDist) * cos(brng)
            val lat2 = asin(sinLat2.coerceIn(-1.0, 1.0))
            val lon2 = lon1 + atan2(
                sin(brng) * sin(angDist) * cos(lat1),
                cos(angDist) - sin(lat1) * sinLat2,
            )

            return (lat2 * 180.0 / PI) to (lon2 * 180.0 / PI)
        }
    }
}
