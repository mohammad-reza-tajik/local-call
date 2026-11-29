package com.localcall.audio;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

/** Plays incoming PCM frames on the voice-call stream. */
@SuppressWarnings("deprecation")
final class SpeakerPlayer {

    private AudioTrack track;

    void start() {
        int minBuffer = AudioTrack.getMinBufferSize(AudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        // A few frames of headroom smooth out network jitter.
        int bufferSize = Math.max(minBuffer, AudioConfig.FRAME_BYTES * 6);
        track = new AudioTrack(AudioManager.STREAM_VOICE_CALL, AudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize,
                AudioTrack.MODE_STREAM);
        track.play();
    }

    void write(byte[] pcm, int offset, int length) {
        if (track != null) track.write(pcm, offset, length);
    }

    void release() {
        if (track == null) return;
        try {
            track.stop();
        } catch (IllegalStateException ignored) {
            // Already stopped.
        }
        track.release();
        track = null;
    }
}
