package com.utility.nosignalbeep

import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log

class BeepPlayer {
    private var toneGenerator: ToneGenerator? = null

    @Synchronized
    fun playBeep() {
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            }
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
        } catch (e: RuntimeException) {
            Log.w("BeepPlayer", "Unable to play beep tone", e)
        }
    }

    @Synchronized
    fun release() {
        try {
            toneGenerator?.release()
        } catch (e: RuntimeException) {
            Log.w("BeepPlayer", "Error releasing ToneGenerator", e)
        } finally {
            toneGenerator = null
        }
    }
}
