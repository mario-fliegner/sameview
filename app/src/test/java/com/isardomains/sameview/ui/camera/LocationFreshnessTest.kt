package com.isardomains.sameview.ui.camera

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class LocationFreshnessTest {

    private val now = 1_000_000_000_000L // 1000 s since boot
    private val max = LocationFreshness.MAX_FIX_AGE_NANOS

    @Test
    fun maxFixAge_isExactlyThirtySeconds() {
        assertEquals(30_000_000_000L, max)
    }

    @Test
    fun ageZero_isFresh() {
        assertTrue(LocationFreshness.isFresh(now, now))
    }

    @Test
    fun ageExactlyThirtySeconds_isFresh() {
        assertTrue(LocationFreshness.isFresh(now - max, now))
    }

    @Test
    fun ageThirtySecondsPlusOneNanosecond_isStale() {
        assertFalse(LocationFreshness.isFresh(now - max - 1L, now))
    }

    @Test
    fun hoursOldFix_isStale() {
        assertFalse(LocationFreshness.isFresh(now - 3_600_000_000_000L, now))
    }

    @Test
    fun zeroTimestamp_isInvalid() {
        assertFalse(LocationFreshness.isFresh(0L, now))
    }

    @Test
    fun negativeTimestamp_isInvalid() {
        assertFalse(LocationFreshness.isFresh(-5L, now))
    }

    @Test
    fun futureTimestamp_isInvalid() {
        // e.g. a fix from before a reboot, or a corrupt timestamp
        assertFalse(LocationFreshness.isFresh(now + 1L, now))
    }

    @Test
    fun clockNotStarted_rejectsEveryFix() {
        assertFalse(LocationFreshness.isFresh(1L, 0L))
    }

    @Test
    fun locationOverload_usesElapsedRealtimeNanos_notWallClock() {
        val freshMonotonic = mock<Location>()
        whenever(freshMonotonic.elapsedRealtimeNanos).thenReturn(now - 1_000_000_000L)
        whenever(freshMonotonic.time).thenReturn(1L) // wall clock says "decades old"
        assertTrue(LocationFreshness.isFresh(freshMonotonic, now))

        val staleMonotonic = mock<Location>()
        whenever(staleMonotonic.elapsedRealtimeNanos).thenReturn(now - max - 1L)
        whenever(staleMonotonic.time).thenReturn(System.currentTimeMillis()) // wall clock says "now"
        assertFalse(LocationFreshness.isFresh(staleMonotonic, now))
    }

    @Test
    fun expiryDelay_newFix_isThirtySecondsPlusOneMillisecond() {
        assertEquals(30_001L, LocationFreshness.expiryDelayMillis(now, now))
    }

    @Test
    fun expiryDelay_fixAtExactBoundary_isOneMillisecond_neverZero() {
        assertEquals(1L, LocationFreshness.expiryDelayMillis(now - max, now))
    }

    @Test
    fun expiryDelay_alreadyStale_isOneMillisecond_neverZero() {
        assertEquals(1L, LocationFreshness.expiryDelayMillis(now - max - 5_000_000_000L, now))
    }

    @Test
    fun expiryDelay_fixIsStaleAfterDelay() {
        val fix = now - 12_345_678_901L
        val delayMs = LocationFreshness.expiryDelayMillis(fix, now)
        assertTrue(LocationFreshness.isFresh(fix, now + (delayMs - 1L) * 1_000_000L - 999_999L))
        assertFalse(LocationFreshness.isFresh(fix, now + delayMs * 1_000_000L))
    }
}
