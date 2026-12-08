package com.utility.nosignalbeep

sealed class VoiceCommand {
    data class SetTimer(val minutes: Int) : VoiceCommand()
    data object TellTime : VoiceCommand()
    data object CancelTimer : VoiceCommand()
    data object Unknown : VoiceCommand()
}

object VoiceCommandParser {

    private val numberWords = mapOf(
        "one" to 1,
        "two" to 2,
        "three" to 3,
        "four" to 4,
        "five" to 5,
        "six" to 6,
        "seven" to 7,
        "eight" to 8,
        "nine" to 9,
        "ten" to 10,
        "eleven" to 11,
        "twelve" to 12,
        "fifteen" to 15,
        "twenty" to 20,
        "thirty" to 30,
        "forty" to 40,
        "forty five" to 45,
        "forty-five" to 45,
        "fifty" to 50,
        "sixty" to 60
    )

    private val digitMinuteRegex = Regex("""(\d+)\s*(?:minutes?|mins?|m\b|நிமிடம்|நிமிடங்கள்|நிமிஷம்)""")
    private val keywordNumberRegex = Regex("""(?:timer|remind(?:er)?|alarm|after|in)\s+(\d+)""")

    fun parse(rawText: String): VoiceCommand {
        val text = rawText.lowercase().trim()
        if (text.isEmpty()) return VoiceCommand.Unknown

        if (text.contains("cancel") ||
            text.contains("stop timer") ||
            text.contains("ரத்து") ||
            text.contains("நிறுத்து")
        ) {
            return VoiceCommand.CancelTimer
        }

        val timerMinutes = extractMinutes(text)
        if (timerMinutes != null && timerMinutes in 1..1440) {
            return VoiceCommand.SetTimer(timerMinutes)
        }

        if (text.contains("time") ||
            text.contains("clock") ||
            text.contains("நேரம்") ||
            text.contains("மணி") ||
            text.contains("டைம்")
        ) {
            return VoiceCommand.TellTime
        }

        return VoiceCommand.Unknown
    }

    private fun extractMinutes(text: String): Int? {
        digitMinuteRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        keywordNumberRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return it
        }
        for ((word, value) in numberWords) {
            val wordMinutePattern = Regex("""\b${Regex.escape(word)}\s+(?:minutes?|mins?|நிமிடம்|நிமிஷம்)""")
            if (wordMinutePattern.containsMatchIn(text)) {
                return value
            }
        }
        return null
    }
}
