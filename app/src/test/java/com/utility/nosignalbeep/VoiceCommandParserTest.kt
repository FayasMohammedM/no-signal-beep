package com.utility.nosignalbeep

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun parsesTimeKeywordsInEnglishAndTamil() {
        assertEquals(VoiceCommand.TellTime, VoiceCommandParser.parse("What time is it"))
        assertEquals(VoiceCommand.TellTime, VoiceCommandParser.parse("time"))
        assertEquals(VoiceCommand.TellTime, VoiceCommandParser.parse("இப்போது நேரம் என்ன"))
        assertEquals(VoiceCommand.TellTime, VoiceCommandParser.parse("மணி என்ன"))
    }

    @Test
    fun parsesTimerMinutesFromDigitsAndWords() {
        assertEquals(VoiceCommand.SetTimer(5), VoiceCommandParser.parse("5 minutes"))
        assertEquals(VoiceCommand.SetTimer(10), VoiceCommandParser.parse("set timer 10 minutes"))
        assertEquals(VoiceCommand.SetTimer(15), VoiceCommandParser.parse("remind me in 15 min"))
        assertEquals(VoiceCommand.SetTimer(7), VoiceCommandParser.parse("7 நிமிடம்"))
        assertEquals(VoiceCommand.SetTimer(5), VoiceCommandParser.parse("five minutes"))
        assertEquals(VoiceCommand.SetTimer(20), VoiceCommandParser.parse("timer 20"))
    }

    @Test
    fun parsesCancelTimer() {
        assertEquals(VoiceCommand.CancelTimer, VoiceCommandParser.parse("cancel timer"))
        assertEquals(VoiceCommand.CancelTimer, VoiceCommandParser.parse("stop timer"))
    }

    @Test
    fun returnsUnknownForUnrelatedSpeech() {
        assertEquals(VoiceCommand.Unknown, VoiceCommandParser.parse("hello there"))
    }
}
