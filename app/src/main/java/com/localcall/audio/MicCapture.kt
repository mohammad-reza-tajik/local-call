package com.localcall.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build

/** Reads microphone audio on its own thread and hands it out as fixed-size PCM frames. */
internal class MicCapture {

    fun interface Sink {
        /** The buffer is reused, so copy what you need before returning. */
        fun onFrame(pcm: ByteArray, length: Int)
    }

    fun interface ErrorListener {
        fun onError(error: Exception)
    }

    @Volatile
    private var running = false

    fun start(sink: Sink, errors: ErrorListener) {
        running = true
        Thread({ capture(sink, errors) }, "mic").start()
    }

    fun stop() {
        running = false
    }

    private fun capture(sink: Sink, errors: ErrorListener) {
        var record: AudioRecord? = null
        var effects: AudioEffects? = null
        try {
            val created = createRecord()
            record = created
            if (Build.VERSION.SDK_INT >= 16) effects = AudioEffects.attach(created.audioSessionId)
            created.startRecording()

            val buffer = ByteArray(AudioConfig.FRAME_BYTES)
            while (running) {
                val read = created.read(buffer, 0, buffer.size)
                if (read < 0) throw IllegalStateException("Microphone read failed: $read")
                if (read > 0) sink.onFrame(buffer, read)
            }
        } catch (e: RuntimeException) {
            if (running) errors.onError(e)
        } finally {
            effects?.release()
            if (record != null) {
                try {
                    record.stop()
                } catch (ignored: IllegalStateException) {
                    // Never started.
                }
                record.release()
            }
        }
    }

    /** Prefers the voice-communication source (tuned for calls) and falls back to the plain mic. */
    private fun createRecord(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) throw IllegalStateException("Microphone unavailable")
        val bufferSize = maxOf(minBuffer, AudioConfig.FRAME_BYTES * 4)

        val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
        for (source in sources) {
            try {
                val record = AudioRecord(
                    source, AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferSize,
                )
                if (record.state == AudioRecord.STATE_INITIALIZED) return record
                record.release()
            } catch (ignored: IllegalArgumentException) {
                // Try the next source.
            }
        }
        throw IllegalStateException("Microphone unavailable")
    }
}
