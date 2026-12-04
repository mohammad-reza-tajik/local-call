package com.localcall.audio

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/** Plays incoming PCM frames on the voice-call stream. */
@Suppress("DEPRECATION")
internal class SpeakerPlayer {

    private var track: AudioTrack? = null

    fun start() {
        val minBuffer = AudioTrack.getMinBufferSize(
            AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        // A few frames of headroom smooth out network jitter.
        val bufferSize = maxOf(minBuffer, AudioConfig.FRAME_BYTES * 6)
        val created = AudioTrack(
            AudioManager.STREAM_VOICE_CALL, AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT, bufferSize, AudioTrack.MODE_STREAM,
        )
        track = created
        created.play()
    }

    fun write(pcm: ByteArray, offset: Int, length: Int) {
        track?.write(pcm, offset, length)
    }

    fun release() {
        val current = track ?: return
        try {
            current.stop()
        } catch (ignored: IllegalStateException) {
            // Already stopped.
        }
        current.release()
        track = null
    }
}
