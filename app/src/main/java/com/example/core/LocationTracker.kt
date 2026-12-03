package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import android.os.Looper
import com.example.data.GpsTelemetry
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

class LocationTracker(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val fusedClient = LocationServices.getFusedLocationProviderClient(context)
    private val _telemetry = MutableStateFlow(GpsTelemetry())
    val telemetry: StateFlow<GpsTelemetry> = _telemetry.asStateFlow()

    private var lastGeocodeLocation: Location? = null
    private var lastGeocodeTimeMs: Long = 0L
    private var isTracking = false

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            handleLocationUpdate(location)
        }
    }

    @SuppressLint("MissingPermission")
    fun startTracking() {
        if (isTracking) return
        isTracking = true
        try {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) handleLocationUpdate(loc)
            }
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
                .setMinUpdateIntervalMillis(1500L)
                .setMinUpdateDistanceMeters(1f)
                .build()
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            isTracking = false
        }
    }

    fun stopTracking() {
        if (!isTracking) return
        isTracking = false
        fusedClient.removeLocationUpdates(locationCallback)
    }

    private fun handleLocationUpdate(location: Location) {
        val currentAddress = _telemetry.value.streetAddress
        _telemetry.value = _telemetry.value.copy(
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMeters = location.altitude,
            accuracyMeters = location.accuracy,
            hasFix = true,
            streetAddress = if (currentAddress == "Acquiring GPS fix...") {
                formatCoordsFallback(location.latitude, location.longitude)
            } else {
                currentAddress
            }
        )

        val now = System.currentTimeMillis()
        val prev = lastGeocodeLocation
        val movedMeters = prev?.distanceTo(location) ?: Float.MAX_VALUE
        if (movedMeters >= 15f || now - lastGeocodeTimeMs > 20_000L) {
            lastGeocodeLocation = location
            lastGeocodeTimeMs = now
            reverseGeocode(location.latitude, location.longitude)
        }
    }

    private fun reverseGeocode(lat: Double, lng: Double) {
        if (!Geocoder.isPresent()) return
        val geocoder = Geocoder(context, Locale.getDefault())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                geocoder.getFromLocation(lat, lng, 1) { addresses ->
                    val formatted = formatAddress(addresses.firstOrNull())
                        ?: formatCoordsFallback(lat, lng)
                    _telemetry.value = _telemetry.value.copy(streetAddress = formatted)
                }
            } catch (_: Exception) {
                // Keep coordinate fallback when offline
            }
        } else {
            scope.launch(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(lat, lng, 1)
                    val formatted = formatAddress(addresses?.firstOrNull())
                        ?: formatCoordsFallback(lat, lng)
                    _telemetry.value = _telemetry.value.copy(streetAddress = formatted)
                } catch (_: Exception) {
                    // Offline geocoder fallback
                }
            }
        }
    }

    private fun formatAddress(addr: Address?): String? {
        if (addr == null) return null
        val line = addr.getAddressLine(0)
        if (!line.isNullOrBlank()) return line.take(240)
        val parts = listOfNotNull(
            addr.subThoroughfare,
            addr.thoroughfare,
            addr.locality,
            addr.adminArea
        ).filter { it.isNotBlank() }
        return if (parts.isNotEmpty()) parts.joinToString(" ").take(240) else null
    }

    private fun formatCoordsFallback(lat: Double, lng: Double): String {
        val latDir = if (lat >= 0) "N" else "S"
        val lngDir = if (lng >= 0) "E" else "W"
        return String.format(
            Locale.US,
            "%.5f° %s, %.5f° %s",
            kotlin.math.abs(lat), latDir,
            kotlin.math.abs(lng), lngDir
        )
    }
}
