package com.utility.nosignalbeep

import java.time.Instant
import java.time.ZoneId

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
        val dateTime = Instant.ofEpochMilli(epochMs).atZone(zoneId)
        val hour24 = dateTime.hour
        val minute = dateTime.minute
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val period = when (hour24) {
            in 4..5 -> "அதிகாலை"
            in 6..11 -> "காலை"
            in 12..15 -> "மதியம்"
            in 16..18 -> "மாலை"
            else -> "இரவு"
        }
        return if (minute == 0) {
            "இப்போது நேரம் $period $hour12 மணி"
        } else {
            "இப்போது நேரம் $period $hour12 மணி $minute நிமிடம்"
        }
    }

    fun formatTimerSetTamil(minutes: Int): String {
        return "$minutes நிமிடத்திற்கு நினைவூட்டல் அமைக்கப்பட்டது"
    }

    fun formatTimerFinishedTamil(
        minutes: Int,
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        return "$minutes நிமிடம் முடிந்துவிட்டது. ${formatSpokenTime(epochMs, zoneId)}"
    }

    fun formatTimerCancelledTamil(): String {
        return "நினைவூட்டல் ரத்து செய்யப்பட்டது"
    }
}
