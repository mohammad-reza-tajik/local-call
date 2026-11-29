package com.localcall.network;

import java.nio.charset.Charset;

/** Tiny text protocol for discovery and call signaling: {@code LC1|TYPE|senderId|senderName}. */
public final class ControlMessage {

    public enum Type { HELLO, CALL, ACCEPT, REJECT, BYE }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String MAGIC = "LC1";
    private static final char SEP = '|';

    public final Type type;
    public final String senderId;
    public final String senderName;

    public ControlMessage(Type type, String senderId, String senderName) {
        this.type = type;
        this.senderId = senderId;
        this.senderName = senderName;
    }

    public byte[] encode() {
        String safeName = senderName.replace(SEP, ' ');
        return (MAGIC + SEP + type.name() + SEP + senderId + SEP + safeName).getBytes(UTF8);
    }

    /** @return the decoded message, or null if the bytes are not a valid Local Call packet. */
    public static ControlMessage decode(byte[] bytes, int length) {
        String[] parts = new String(bytes, 0, length, UTF8).split("\\|", 4);
        if (parts.length != 4 || !MAGIC.equals(parts[0])) return null;
        try {
            return new ControlMessage(Type.valueOf(parts[1]), parts[2], parts[3]);
        } catch (IllegalArgumentException unknownType) {
            return null;
        }
    }
}
