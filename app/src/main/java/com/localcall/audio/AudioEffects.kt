package com.localcall.audio

import android.annotation.TargetApi
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor

/**
 * Echo cancellation and noise suppression. These classes only exist from Android 4.1 (API 16), so
 * callers must check the SDK version before touching this class.
 */
@TargetApi(16)
internal class AudioEffects private constructor() {

    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null

    fun release() {
        echo?.release()
        noise?.release()
    }

    companion object {
        fun attach(audioSessionId: Int): AudioEffects {
            val effects = AudioEffects()
            if (AcousticEchoCanceler.isAvailable()) {
                val echo = AcousticEchoCanceler.create(audioSessionId)
                echo?.setEnabled(true)
                effects.echo = echo
            }
            if (NoiseSuppressor.isAvailable()) {
                val noise = NoiseSuppressor.create(audioSessionId)
                noise?.setEnabled(true)
                effects.noise = noise
            }
            return effects
        }
    }
}
