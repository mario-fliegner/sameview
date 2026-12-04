package com.isardomains.sameview.ui.camera

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper

open class LocationProvider internal constructor(
    private val locationManager: LocationManager?,
    // Injects main looper; overridable in tests to avoid Android stub null returns.
    private val looperProvider: () -> Looper? = {
        @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
        val l: Looper? = Looper.getMainLooper()
        l
    }
) {
    constructor(context: Context) : this(
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    )

    open fun startUpdates(listener: LocationListener) {
        val looper = looperProvider() ?: return
        try {
            locationManager?.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, MIN_INTERVAL_MS, MIN_DISTANCE_M, listener, looper
            )
        } catch (_: SecurityException) { }
        try {
            locationManager?.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER, MIN_INTERVAL_MS, MIN_DISTANCE_M, listener, looper
            )
        } catch (_: SecurityException) { }
        catch (_: IllegalArgumentException) { }
    }

    open fun stopUpdates(listener: LocationListener) {
        try {
            locationManager?.removeUpdates(listener)
        } catch (_: Exception) { }
    }

    /**
     * Returns the cached last-known fix of a single [provider], or null. Never activates sensors.
     * Freshness is not checked here; callers validate each candidate individually.
     */
    open fun getLastKnown(provider: String): Location? = try {
        locationManager?.getLastKnownLocation(provider)
    } catch (_: SecurityException) { null }
    catch (_: IllegalArgumentException) { null }

    /**
     * Returns the newer of the cached GPS and NETWORK fixes, ordered by the monotonic
     * [Location.getElapsedRealtimeNanos] (wall-clock [Location.getTime] is not monotonic).
     * A fix without a valid monotonic timestamp never hides one that has one.
     */
    open fun getLastKnown(): Location? {
        val gps = getLastKnown(LocationManager.GPS_PROVIDER)
        val net = getLastKnown(LocationManager.NETWORK_PROVIDER)
        return when {
            gps != null && net != null -> when {
                net.elapsedRealtimeNanos <= 0L -> gps
                gps.elapsedRealtimeNanos <= 0L -> net
                gps.elapsedRealtimeNanos >= net.elapsedRealtimeNanos -> gps
                else -> net
            }
            gps != null -> gps
            else -> net
        }
    }

    companion object {
        const val MIN_INTERVAL_MS = 8000L
        const val MIN_DISTANCE_M = 3f
    }
}
