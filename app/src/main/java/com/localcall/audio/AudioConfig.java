package com.localcall.audio;

/** 16 kHz mono PCM, sent in 20 ms frames: clear voice at about 256 kbit/s, trivial for local Wi-Fi. */
final class AudioConfig {
    static final int SAMPLE_RATE = 16_000;
    static final int FRAME_MS = 20;
    static final int FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000;
    static final int FRAME_BYTES = FRAME_SAMPLES * 2;

    private AudioConfig() {}
}
