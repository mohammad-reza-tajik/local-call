package com.localcall.call;

/** Immutable snapshot of where the current call stands. */
public final class CallState {

    public enum Kind { IDLE, OUTGOING, INCOMING, ACTIVE }

    private static final CallState IDLE = new CallState(Kind.IDLE, null, 0);

    public final Kind kind;
    /** The other side of the call; null when idle. */
    public final Peer peer;
    /** {@link android.os.SystemClock#elapsedRealtime()} when talking began; only meaningful when ACTIVE. */
    public final long startedAt;

    private CallState(Kind kind, Peer peer, long startedAt) {
        this.kind = kind;
        this.peer = peer;
        this.startedAt = startedAt;
    }

    public static CallState idle() { return IDLE; }
    public static CallState outgoing(Peer peer) { return new CallState(Kind.OUTGOING, peer, 0); }
    public static CallState incoming(Peer peer) { return new CallState(Kind.INCOMING, peer, 0); }
    public static CallState active(Peer peer, long startedAt) { return new CallState(Kind.ACTIVE, peer, startedAt); }

    public boolean isIdle() { return kind == Kind.IDLE; }

    public boolean involves(Peer other) {
        return peer != null && peer.id.equals(other.id);
    }
}
