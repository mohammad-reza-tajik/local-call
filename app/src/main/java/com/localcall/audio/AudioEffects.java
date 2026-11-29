package com.localcall.audio;

import android.annotation.TargetApi;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;

/**
 * Echo cancellation and noise suppression. These classes only exist from Android 4.1 (API 16), so
 * callers must check the SDK version before touching this class.
 */
@TargetApi(16)
final class AudioEffects {

    private AcousticEchoCanceler echo;
    private NoiseSuppressor noise;

    static AudioEffects attach(int audioSessionId) {
        AudioEffects effects = new AudioEffects();
        if (AcousticEchoCanceler.isAvailable()) {
            effects.echo = AcousticEchoCanceler.create(audioSessionId);
            if (effects.echo != null) effects.echo.setEnabled(true);
        }
        if (NoiseSuppressor.isAvailable()) {
            effects.noise = NoiseSuppressor.create(audioSessionId);
            if (effects.noise != null) effects.noise.setEnabled(true);
        }
        return effects;
    }

    void release() {
        if (echo != null) echo.release();
        if (noise != null) noise.release();
    }
}
