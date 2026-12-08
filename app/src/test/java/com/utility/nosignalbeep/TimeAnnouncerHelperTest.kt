package com.utility.nosignalbeep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class TimeAnnouncerHelperTest {

    @Test
    fun nextAnnouncementDelayAlignsToClockInterval() {
        // 10 minutes = 600,000 ms. At 123,000 ms past the boundary, remaining is 477,000 ms.
        val now = 1_800_000L + 123_000L
        val delay = TimeAnnouncerHelper.nextAnnouncementDelayMs(now, 10)
        assertEquals(477_000L, delay)
    }

    @Test
    fun nextAnnouncementDelayOnExactBoundaryWaitsFullInterval() {
        val now = 1_800_000L // Exact multiple of 30 minutes
        val delay = TimeAnnouncerHelper.nextAnnouncementDelayMs(now, 30)
        assertEquals(1_800_000L, delay)
    }

    @Test
    fun formatSpokenTimeIncludesPrefix() {
        val spoken = TimeAnnouncerHelper.formatSpokenTime(0L, ZoneOffset.UTC)
        assertTrue(spoken.startsWith("The time is "))
    }
}
