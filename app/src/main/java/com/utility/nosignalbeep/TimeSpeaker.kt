package com.utility.nosignalbeep

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class TimeSpeaker(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var useEnglishFallback: Boolean = false
    private var pendingText: String? = null
    private var pendingFallbackEpochMs: Long? = null

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttributes)
        .build()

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
                        Log.w("TimeSpeaker", "Tamil TTS unavailable (result=$langResult), falling back to English")
                        useEnglishFallback = true
                        engine.language = Locale.ENGLISH
                    }
                    engine.setAudioAttributes(speechAttributes)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            audioManager.abandonAudioFocusRequest(focusRequest)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            audioManager.abandonAudioFocusRequest(focusRequest)
                        }
                    })
                    isReady = true
                    val queuedEpoch = pendingFallbackEpochMs
                    val queuedText = pendingText
                    pendingFallbackEpochMs = null
                    pendingText = null
                    if (queuedEpoch != null && useEnglishFallback) {
                        speakNow(formatEnglishTime(queuedEpoch))
                    } else if (queuedText != null) {
                        speakNow(queuedText)
                    }
                }
            } else {
                Log.w("TimeSpeaker", "TextToSpeech init failed with status=$status")
            }
        }
    }

    fun speakTime(epochMs: Long = System.currentTimeMillis()) {
        if (isReady) {
            val text = if (useEnglishFallback) {
                formatEnglishTime(epochMs)
            } else {
                TimeAnnouncerHelper.formatSpokenTime(epochMs)
            }
            speakNow(text)
        } else {
            pendingFallbackEpochMs = epochMs
            pendingText = TimeAnnouncerHelper.formatSpokenTime(epochMs)
        }
    }

    fun speakText(text: String) {
        if (isReady) {
            speakNow(text)
        } else {
            pendingText = text
        }
    }

    private fun formatEnglishTime(epochMs: Long): String {
        val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        val formatted = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(formatter)
        return "The time is $formatted"
    }

    private fun speakNow(text: String) {
        try {
            audioManager.requestAudioFocus(focusRequest)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "time_announcement")
        } catch (e: RuntimeException) {
            audioManager.abandonAudioFocusRequest(focusRequest)
            Log.w("TimeSpeaker", "Unable to speak time", e)
        }
    }

    fun release() {
        try {
            audioManager.abandonAudioFocusRequest(focusRequest)
            tts?.stop()
            tts?.shutdown()
        } catch (e: RuntimeException) {
            Log.w("TimeSpeaker", "Error releasing TextToSpeech", e)
        } finally {
            tts = null
            isReady = false
            pendingText = null
            pendingFallbackEpochMs = null
        }
    }
}
