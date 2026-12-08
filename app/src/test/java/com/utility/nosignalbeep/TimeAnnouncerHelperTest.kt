package com.utility.nosignalbeep

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class TimeAnnouncerHelperTest {

    @Test
    fun nextAnnouncementDelayAlignsToClockInterval() {
        val now = 1_800_000L + 123_000L
        val delay = TimeAnnouncerHelper.nextAnnouncementDelayMs(now, 10)
        assertEquals(477_000L, delay)
    }

    @Test
    fun nextAnnouncementDelayOnExactBoundaryWaitsFullInterval() {
        val now = 1_800_000L
        val delay = TimeAnnouncerHelper.nextAnnouncementDelayMs(now, 30)
        assertEquals(1_800_000L, delay)
    }

    @Test
    fun formatSpokenTimeMorningExactHourInTamil() {
        val epochMs = ZonedDateTime.of(2026, 12, 8, 8, 0, 0, 0, ZoneOffset.UTC)
            .toInstant().toEpochMilli()
        val spoken = TimeAnnouncerHelper.formatSpokenTime(epochMs, ZoneOffset.UTC)
        assertEquals("இப்போது நேரம் காலை 8 மணி", spoken)
    }

    @Test
    fun formatSpokenTimeNightWithMinutesInTamil() {
        val epochMs = ZonedDateTime.of(2026, 12, 8, 20, 30, 0, 0, ZoneOffset.UTC)
            .toInstant().toEpochMilli()
        val spoken = TimeAnnouncerHelper.formatSpokenTime(epochMs, ZoneOffset.UTC)
        assertEquals("இப்போது நேரம் இரவு 8 மணி 30 நிமிடம்", spoken)
    }
}
