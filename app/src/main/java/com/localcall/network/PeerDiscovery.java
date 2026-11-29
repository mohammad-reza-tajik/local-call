package com.localcall.network;

import android.os.SystemClock;
import com.localcall.call.Identity;
import com.localcall.call.Peer;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Announces this device with broadcasts and keeps the list of the others. Not thread-safe: the
 * call engine uses it from its own thread only.
 */
public final class PeerDiscovery {

    public interface IdentitySource {
        Identity get();
    }

    private static final long PEER_TIMEOUT_MS = 7_000;

    private final ControlChannel channel;
    private final IdentitySource identity;
    private final Map<String, Peer> peers = new HashMap<>();

    public PeerDiscovery(ControlChannel channel, IdentitySource identity) {
        this.channel = channel;
        this.identity = identity;
    }

    public void announce() {
        Identity me = identity.get();
        channel.broadcast(new ControlMessage(ControlMessage.Type.HELLO, me.id, me.name));
    }

    /** @return true if the visible list of peers changed. */
    public boolean handle(ControlMessage message, InetAddress from) {
        if (message.type != ControlMessage.Type.HELLO) return false;
        Peer old = peers.get(message.senderId);
        Peer updated = new Peer(message.senderId, message.senderName, from, SystemClock.elapsedRealtime());
        peers.put(updated.id, updated);
        return old == null || !old.name.equals(updated.name) || !old.address.equals(updated.address);
    }

    /** Drops peers we have not heard from lately. @return true if any were removed. */
    public boolean prune() {
        long cutoff = SystemClock.elapsedRealtime() - PEER_TIMEOUT_MS;
        boolean removed = false;
        for (Iterator<Peer> it = peers.values().iterator(); it.hasNext(); ) {
            if (it.next().lastSeen < cutoff) {
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    /** @return true if there was anything to clear. */
    public boolean clear() {
        boolean hadPeers = !peers.isEmpty();
        peers.clear();
        return hadPeers;
    }

    public List<Peer> list() {
        List<Peer> sorted = new ArrayList<>(peers.values());
        Collections.sort(sorted, new Comparator<Peer>() {
            @Override
            public int compare(Peer a, Peer b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return sorted;
    }
}
