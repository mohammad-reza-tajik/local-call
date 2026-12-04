package com.localcall.call

/** Immutable snapshot of where the current call stands. */
class CallState private constructor(
    val kind: Kind,
    /** The other side of the call; null when idle. */
    val peer: Peer?,
    /** [android.os.SystemClock.elapsedRealtime] when talking began; only meaningful when ACTIVE. */
    val startedAt: Long,
) {

    enum class Kind { IDLE, OUTGOING, INCOMING, ACTIVE }

    val isIdle: Boolean
        get() = kind == Kind.IDLE

    fun involves(other: Peer): Boolean = peer != null && peer.id == other.id

    companion object {
        private val IDLE = CallState(Kind.IDLE, null, 0)

        fun idle(): CallState = IDLE
        fun outgoing(peer: Peer): CallState = CallState(Kind.OUTGOING, peer, 0)
        fun incoming(peer: Peer): CallState = CallState(Kind.INCOMING, peer, 0)
        fun active(peer: Peer, startedAt: Long): CallState = CallState(Kind.ACTIVE, peer, startedAt)
    }
}
