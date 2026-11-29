package com.localcall.call;

import java.net.InetAddress;

/** Another device discovered on the local network. */
public final class Peer {
    public final String id;
    public final String name;
    public final InetAddress address;
    /** {@link android.os.SystemClock#elapsedRealtime()} when we last heard from this peer. */
    public final long lastSeen;

    public Peer(String id, String name, InetAddress address, long lastSeen) {
        this.id = id;
        this.name = name;
        this.address = address;
        this.lastSeen = lastSeen;
    }

    public String host() {
        String host = address.getHostAddress();
        return host == null ? "" : host;
    }
}
