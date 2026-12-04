package com.localcall.call

import java.net.InetAddress

/**
 * Another device discovered on the local network. [lastSeen] is
 * [android.os.SystemClock.elapsedRealtime] when we last heard from it.
 */
class Peer(val id: String, val name: String, val address: InetAddress, val lastSeen: Long) {

    val host: String
        get() = address.hostAddress ?: ""
}
