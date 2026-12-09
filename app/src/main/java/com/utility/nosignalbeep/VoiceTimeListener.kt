package com.utility.nosignalbeep

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class VoiceTimeListener(
    private val context: Context,
    private val onSpeechDetected: (String) -> Unit,
    private val onStatusChanged: (String) -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening: Boolean = false
    private var continuousMode: Boolean = false

    private val restartRunnable = Runnable {
        if (continuousMode) {
            beginRecognition()
        }
    }

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening(continuous: Boolean) {
        if (!isAvailable()) {
            onStatusChanged("Speech recognition not available on this device")
            return
        }
        continuousMode = continuous
        mainHandler.removeCallbacks(restartRunnable)
        beginRecognition()
    }

    fun stopListening() {
        continuousMode = false
        isListening = false
        mainHandler.removeCallbacks(restartRunnable)
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: RuntimeException) {
        }
        onStatusChanged("Voice listen off")
    }

    fun destroy() {
        stopListening()
        try {
            speechRecognizer?.destroy()
        } catch (_: RuntimeException) {
        } finally {
            speechRecognizer = null
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer {
        val existing = speechRecognizer
        if (existing != null) return existing

        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                onStatusChanged("Listening... say anything to hear the time")
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isListening = false
            }

            override fun onError(error: Int) {
                isListening = false
                if (continuousMode && (
                        error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        )
                ) {
                    mainHandler.postDelayed(restartRunnable, 400L)
                } else if (continuousMode && error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    mainHandler.postDelayed(restartRunnable, 1000L)
                } else {
                    continuousMode = false
                    onStatusChanged("Voice error ($error) — tap Ask Time by Voice to retry")
                }
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spokenText = matches?.firstOrNull()?.trim().orEmpty()
                if (spokenText.isNotEmpty()) {
                    onSpeechDetected(spokenText)
                    onStatusChanged("Heard: \"$spokenText\"")
                }
                if (continuousMode) {
                    // Delay restart so the recognizer doesn't pick up our own Tamil TTS output
                    mainHandler.postDelayed(restartRunnable, 2800L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        speechRecognizer = recognizer
        return recognizer
    }

    private fun beginRecognition() {
        val recognizer = ensureRecognizer()
        if (isListening) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            recognizer.startListening(intent)
        } catch (_: RuntimeException) {
            onStatusChanged("Unable to start voice recognition")
        }
    }
}
