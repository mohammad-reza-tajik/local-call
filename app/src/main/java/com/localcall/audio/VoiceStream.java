package com.localcall.audio;

import android.os.SystemClock;
import com.localcall.network.NetworkConfig;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;

/**
 * Full-duplex voice with one peer over UDP.
 *
 * <p>Packet layout: 2-byte big-endian sequence number, then 16-bit PCM. A packet with no PCM is a
 * keep-alive (sent while muted) so the other side can tell the link is still up.
 */
public final class VoiceStream {

    public interface FailureListener {
        /** Called from a background thread, at most while the stream is running. */
        void onFailure(VoiceStream stream, Exception error);
    }

    private static final int HEADER_BYTES = 2;
    private static final int RECEIVE_TIMEOUT_MS = 200;

    private final InetAddress remote;
    private final FailureListener failureListener;
    private final MicCapture mic = new MicCapture();

    private volatile boolean running;
    private volatile boolean muted;
    private volatile long lastHeardAt = SystemClock.elapsedRealtime();
    private DatagramSocket socket;
    private int sequence; // Only touched by the mic thread.

    public VoiceStream(InetAddress remote, FailureListener failureListener) {
        this.remote = remote;
        this.failureListener = failureListener;
    }

    /** Opens the audio port and starts sending and receiving. @throws IOException if the port is busy. */
    public void start() throws IOException {
        final DatagramSocket s = new DatagramSocket(null);
        try {
            s.setReuseAddress(true);
            s.setSoTimeout(RECEIVE_TIMEOUT_MS);
            s.bind(new InetSocketAddress(NetworkConfig.AUDIO_PORT));
        } catch (IOException e) {
            s.close();
            throw e;
        }
        socket = s;
        running = true;

        Thread receiver = new Thread(new Runnable() {
            @Override
            public void run() {
                receiveLoop(s);
            }
        }, "voice-rx");
        receiver.setDaemon(true);
        receiver.start();

        mic.start(new MicCapture.Sink() {
            @Override
            public void onFrame(byte[] pcm, int length) {
                sendFrame(pcm, length);
            }
        }, new MicCapture.ErrorListener() {
            @Override
            public void onError(Exception error) {
                fail(error);
            }
        });
    }

    public void stop() {
        running = false;
        mic.stop();
        DatagramSocket s = socket;
        if (s != null) s.close();
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    /** Last time any packet from the peer arrived ({@link SystemClock#elapsedRealtime()}). */
    public long lastHeardAt() {
        return lastHeardAt;
    }

    private void sendFrame(byte[] pcm, int length) {
        DatagramSocket s = socket;
        if (!running || s == null) return;

        int payload = muted ? 0 : length;
        byte[] data = new byte[HEADER_BYTES + payload];
        data[0] = (byte) (sequence >> 8);
        data[1] = (byte) sequence;
        System.arraycopy(pcm, 0, data, HEADER_BYTES, payload);
        try {
            s.send(new DatagramPacket(data, data.length, remote, NetworkConfig.AUDIO_PORT));
        } catch (IOException ignored) {
            // Brief network hiccup: drop the frame; the watchdog handles a real outage.
        }
        sequence = (sequence + 1) & 0xFFFF;
    }

    private void receiveLoop(DatagramSocket s) {
        SpeakerPlayer player = new SpeakerPlayer();
        try {
            player.start();
        } catch (RuntimeException e) {
            fail(e);
            return;
        }

        byte[] buffer = new byte[HEADER_BYTES + AudioConfig.FRAME_BYTES * 2];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        int lastSequence = -1;
        try {
            while (running) {
                packet.setLength(buffer.length);
                try {
                    s.receive(packet);
                } catch (SocketTimeoutException timeout) {
                    continue;
                } catch (IOException e) {
                    if (running) fail(e);
                    break;
                }
                if (!remote.equals(packet.getAddress())) continue;
                lastHeardAt = SystemClock.elapsedRealtime();

                int pcmLength = packet.getLength() - HEADER_BYTES;
                if (pcmLength <= 0) continue;
                int seq = ((buffer[0] & 0xFF) << 8) | (buffer[1] & 0xFF);
                if (isStale(seq, lastSequence)) continue;
                lastSequence = seq;
                player.write(buffer, HEADER_BYTES, pcmLength);
            }
        } finally {
            player.release();
        }
    }

    /** True for duplicates and packets that arrived after a newer one (16-bit wraparound aware). */
    private static boolean isStale(int sequence, int last) {
        if (last < 0) return false;
        int diff = (sequence - last) & 0xFFFF;
        return diff == 0 || diff > 0x8000;
    }

    private void fail(Exception error) {
        if (running) failureListener.onFailure(this, error);
    }
}
