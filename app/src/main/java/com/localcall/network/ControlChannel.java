package com.localcall.network;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * One UDP socket shared by discovery and call signaling. Messages are delivered to the listener
 * on a background thread.
 */
public final class ControlChannel {

    public interface Listener {
        void onMessage(ControlMessage message, InetAddress from);
    }

    private final Listener listener;
    private volatile DatagramSocket socket;

    public ControlChannel(Listener listener) {
        this.listener = listener;
    }

    /** @throws IOException if the port cannot be opened. */
    public synchronized void start() throws IOException {
        if (socket != null) return;
        final DatagramSocket s = new DatagramSocket(null);
        try {
            s.setReuseAddress(true);
            s.setBroadcast(true);
            s.bind(new InetSocketAddress(NetworkConfig.CONTROL_PORT));
        } catch (IOException e) {
            s.close();
            throw e;
        }
        socket = s;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                receiveLoop(s);
            }
        }, "control-rx");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        DatagramSocket s = socket;
        socket = null;
        if (s != null) s.close();
    }

    public void send(ControlMessage message, InetAddress to) {
        DatagramSocket s = socket;
        if (s == null) return;
        byte[] data = message.encode();
        try {
            s.send(new DatagramPacket(data, data.length, to, NetworkConfig.CONTROL_PORT));
        } catch (IOException ignored) {
            // Transient network error; callers retry where it matters.
        }
    }

    public void broadcast(ControlMessage message) {
        for (InetAddress address : NetworkUtils.broadcastAddresses()) {
            send(message, address);
        }
    }

    private void receiveLoop(DatagramSocket s) {
        byte[] buffer = new byte[512];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (!s.isClosed()) {
            try {
                packet.setLength(buffer.length);
                s.receive(packet);
                ControlMessage message = ControlMessage.decode(packet.getData(), packet.getLength());
                if (message != null) listener.onMessage(message, packet.getAddress());
            } catch (IOException e) {
                if (s.isClosed()) break;
            }
        }
    }
}
