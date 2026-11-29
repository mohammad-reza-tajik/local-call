package com.localcall.audio;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;

/** Reads microphone audio on its own thread and hands it out as fixed-size PCM frames. */
final class MicCapture {

    interface Sink {
        /** The buffer is reused, so copy what you need before returning. */
        void onFrame(byte[] pcm, int length);
    }

    interface ErrorListener {
        void onError(Exception error);
    }

    private volatile boolean running;

    void start(final Sink sink, final ErrorListener errors) {
        running = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                capture(sink, errors);
            }
        }, "mic").start();
    }

    void stop() {
        running = false;
    }

    private void capture(Sink sink, ErrorListener errors) {
        AudioRecord record = null;
        AudioEffects effects = null;
        try {
            record = createRecord();
            if (Build.VERSION.SDK_INT >= 16) effects = AudioEffects.attach(record.getAudioSessionId());
            record.startRecording();

            byte[] buffer = new byte[AudioConfig.FRAME_BYTES];
            while (running) {
                int read = record.read(buffer, 0, buffer.length);
                if (read < 0) throw new IllegalStateException("Microphone read failed: " + read);
                if (read > 0) sink.onFrame(buffer, read);
            }
        } catch (RuntimeException e) {
            if (running) errors.onError(e);
        } finally {
            if (effects != null) effects.release();
            if (record != null) {
                try {
                    record.stop();
                } catch (IllegalStateException ignored) {
                    // Never started.
                }
                record.release();
            }
        }
    }

    /** Prefers the voice-communication source (tuned for calls) and falls back to the plain mic. */
    private AudioRecord createRecord() {
        int minBuffer = AudioRecord.getMinBufferSize(AudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) throw new IllegalStateException("Microphone unavailable");
        int bufferSize = Math.max(minBuffer, AudioConfig.FRAME_BYTES * 4);

        int[] sources = {MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            try {
                AudioRecord record = new AudioRecord(source, AudioConfig.SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
                if (record.getState() == AudioRecord.STATE_INITIALIZED) return record;
                record.release();
            } catch (IllegalArgumentException ignored) {
                // Try the next source.
            }
        }
        throw new IllegalStateException("Microphone unavailable");
    }
}
