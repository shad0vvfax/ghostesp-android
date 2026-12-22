package com.ghostesp.companion.gps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.ghostesp.companion.data.GpsFix
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Backs the Wardrive map with phone-side GPS fixes, for boards that lack an
 * on-board module. Uses Google Play Services FusedLocationProvider; silently
 * no-ops until the host grants ACCESS_FINE/COARSE_LOCATION.
 */
class PhoneGpsSource(private val context: Context) {
    private val client: FusedLocationProviderClient = LocationServices.getFusedLocationProviderClient(context)
    private var callback: LocationCallback? = null
    private var listener: ((GpsFix) -> Unit)? = null

    fun hasPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    fun start(intervalMs: Long = 1000L, onFix: (GpsFix) -> Unit): Boolean {
        if (!hasPermission()) return false
        stop()
        listener = onFix
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(500L)
            .setWaitForAccurateLocation(false)
            .build()
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                listener?.invoke(loc.toGpsFix())
            }
        }
        callback = cb
        return try {
            client.requestLocationUpdates(request, cb, Looper.getMainLooper())
            true
        } catch (_: SecurityException) {
            callback = null
            listener = null
            false
        }
    }

    fun stop() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
        listener = null
    }

    private fun Location.toGpsFix(): GpsFix = GpsFix(
        tMs = System.currentTimeMillis(),
        lat = latitude,
        lon = longitude,
        altM = if (hasAltitude()) altitude else null,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        satellites = extras?.getInt("satellites")?.takeIf { it > 0 },
        hasFix = true,
    )
}
