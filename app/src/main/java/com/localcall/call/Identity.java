package com.localcall.call;

/** The local user, as announced to others on the network. */
public final class Identity {
    public final String id;
    public final String name;

    public Identity(String id, String name) {
        this.id = id;
        this.name = name;
    }
}
