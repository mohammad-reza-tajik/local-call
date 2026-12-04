package com.localcall.network

import android.os.SystemClock
import com.localcall.call.Identity
import com.localcall.call.Peer
import java.net.InetAddress

/**
 * Announces this device with broadcasts and keeps the list of the others. Not thread-safe: the
 * call engine uses it from its own thread only.
 */
class PeerDiscovery(private val channel: ControlChannel, private val identity: IdentitySource) {

    fun interface IdentitySource {
        fun get(): Identity
    }

    private val peers = HashMap<String, Peer>()

    fun announce() {
        val me = identity.get()
        channel.broadcast(ControlMessage(ControlMessage.Type.HELLO, me.id, me.name))
    }

    /** Returns true if the visible list of peers changed. */
    fun handle(message: ControlMessage, from: InetAddress): Boolean {
        if (message.type != ControlMessage.Type.HELLO) return false
        val old = peers[message.senderId]
        val updated = Peer(message.senderId, message.senderName, from, SystemClock.elapsedRealtime())
        peers[updated.id] = updated
        return old == null || old.name != updated.name || old.address != updated.address
    }

    /** Drops peers we have not heard from lately. Returns true if any were removed. */
    fun prune(): Boolean {
        val cutoff = SystemClock.elapsedRealtime() - PEER_TIMEOUT_MS
        return peers.values.removeAll { it.lastSeen < cutoff }
    }

    /** Returns true if there was anything to clear. */
    fun clear(): Boolean {
        val hadPeers = peers.isNotEmpty()
        peers.clear()
        return hadPeers
    }

    fun list(): List<Peer> =
        peers.values.sortedWith(Comparator { a, b -> a.name.compareTo(b.name, ignoreCase = true) })

    private companion object {
        const val PEER_TIMEOUT_MS = 7_000L
    }
}
