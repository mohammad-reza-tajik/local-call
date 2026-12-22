package com.localcall.call

/** Immutable snapshot of where the current call stands. */
class CallState private constructor(
    val kind: Kind,
    /** The other side of the call; null when idle. */
    val peer: Peer?,
    /** [android.os.SystemClock.elapsedRealtime] when talking began; only meaningful when ACTIVE. */
    val startedAt: Long,
    val video: Boolean,
) {

    enum class Kind { IDLE, OUTGOING, INCOMING, ACTIVE }

    val isIdle: Boolean
        get() = kind == Kind.IDLE

    fun involves(other: Peer): Boolean = peer != null && peer.id == other.id

    companion object {
        private val IDLE = CallState(Kind.IDLE, null, 0, false)

        fun idle(): CallState = IDLE
        fun outgoing(peer: Peer, video: Boolean): CallState = CallState(Kind.OUTGOING, peer, 0, video)
        fun incoming(peer: Peer, video: Boolean): CallState = CallState(Kind.INCOMING, peer, 0, video)
        fun active(peer: Peer, startedAt: Long, video: Boolean): CallState =
            CallState(Kind.ACTIVE, peer, startedAt, video)
    }
}
