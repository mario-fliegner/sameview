package com.isardomains.sameview.ui.camera

import android.location.Location

/**
 * Freshness contract for device location fixes (see GPS_RECREATION_SYSTEM_V1.md §6).
 *
 * A fix is fresh when its monotonic timestamp ([Location.getElapsedRealtimeNanos]) is valid and
 * its age relative to `SystemClock.elapsedRealtimeNanos()` is between 0 and
 * [MAX_FIX_AGE_NANOS], both inclusive. Wall-clock time ([Location.getTime]) is never used for
 * freshness because it is not monotonic.
 *
 * The same contract applies to guidance display and to capture-time geotagging.
 * Freshness is independent of accuracy; accuracy rules are not part of this contract.
 */
internal object LocationFreshness {

    /** Maximum age of a fresh fix: exactly 30 s is fresh, 30 s + 1 ns is stale. */
    const val MAX_FIX_AGE_NANOS: Long = 30_000_000_000L

    fun isFresh(location: Location, nowElapsedRealtimeNanos: Long): Boolean =
        isFresh(location.elapsedRealtimeNanos, nowElapsedRealtimeNanos)

    /**
     * Returns false for a missing/invalid timestamp (`<= 0`) and for a fix that lies in the
     * future relative to [nowElapsedRealtimeNanos] (e.g. a timestamp from before a reboot).
     */
    fun isFresh(fixElapsedRealtimeNanos: Long, nowElapsedRealtimeNanos: Long): Boolean {
        if (fixElapsedRealtimeNanos <= 0L) return false
        val ageNanos = nowElapsedRealtimeNanos - fixElapsedRealtimeNanos
        return ageNanos in 0L..MAX_FIX_AGE_NANOS
    }

    /**
     * Delay in milliseconds after which a fix that is fresh at [nowElapsedRealtimeNanos] is
     * guaranteed to be stale. Always at least 1 ms, so a scheduled expiry check never runs with
     * zero delay.
     */
    fun expiryDelayMillis(fixElapsedRealtimeNanos: Long, nowElapsedRealtimeNanos: Long): Long {
        val remainingNanos = MAX_FIX_AGE_NANOS - (nowElapsedRealtimeNanos - fixElapsedRealtimeNanos)
        return remainingNanos.coerceAtLeast(0L) / 1_000_000L + 1L
    }
}
