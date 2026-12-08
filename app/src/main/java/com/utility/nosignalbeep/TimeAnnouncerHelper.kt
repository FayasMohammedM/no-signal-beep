package com.utility.nosignalbeep

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeAnnouncerHelper {

    fun nextAnnouncementDelayMs(nowEpochMs: Long, intervalMinutes: Int): Long {
        val safeIntervalMinutes = intervalMinutes.coerceAtLeast(1)
        val intervalMs = safeIntervalMinutes * 60_000L
        val remainder = nowEpochMs % intervalMs
        return if (remainder == 0L) intervalMs else intervalMs - remainder
    }

    fun formatSpokenTime(
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
        val timeText = Instant.ofEpochMilli(epochMs).atZone(zoneId).format(formatter)
        return "The time is $timeText"
    }
}
