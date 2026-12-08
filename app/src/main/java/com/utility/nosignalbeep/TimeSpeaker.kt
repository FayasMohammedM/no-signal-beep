package com.utility.nosignalbeep

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

class TimeSpeaker(context: Context) {

    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var pendingText: String? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    val tamilLocale = Locale("ta", "IN")
                    val langResult = engine.setLanguage(tamilLocale)
                    if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                        langResult == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        Log.w("TimeSpeaker", "Tamil TTS language not fully available (result=$langResult)")
                    }
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    isReady = true
                    pendingText?.let { text ->
                        pendingText = null
                        speakNow(text)
                    }
                }
            } else {
                Log.w("TimeSpeaker", "TextToSpeech init failed with status=$status")
            }
        }
    }

    fun speakTime(epochMs: Long = System.currentTimeMillis()) {
        speakText(TimeAnnouncerHelper.formatSpokenTime(epochMs))
    }

    fun speakText(text: String) {
        if (isReady) {
            speakNow(text)
        } else {
            pendingText = text
        }
    }

    private fun speakNow(text: String) {
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "time_announcement")
        } catch (e: RuntimeException) {
            Log.w("TimeSpeaker", "Unable to speak time", e)
        }
    }

    fun release() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: RuntimeException) {
            Log.w("TimeSpeaker", "Error releasing TextToSpeech", e)
        } finally {
            tts = null
            isReady = false
            pendingText = null
        }
    }
}
