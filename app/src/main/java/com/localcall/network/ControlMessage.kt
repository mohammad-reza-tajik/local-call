package com.localcall.network

/** Tiny text protocol for discovery and call signaling: `LC1|TYPE|senderId|senderName`. */
class ControlMessage(val type: Type, val senderId: String, val senderName: String) {

    enum class Type { HELLO, CALL, ACCEPT, REJECT, BYE, CHAT, VCALL }

    fun encode(): ByteArray {
        val safeName = senderName.replace(SEP, ' ')
        return "$MAGIC$SEP${type.name}$SEP$senderId$SEP$safeName".toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val MAGIC = "LC1"
        private const val SEP = '|'

        /** Returns the decoded message, or null if the bytes are not a valid Local Call packet. */
        fun decode(bytes: ByteArray, length: Int): ControlMessage? {
            val parts = String(bytes, 0, length, Charsets.UTF_8).split(SEP, limit = 4)
            if (parts.size != 4 || parts[0] != MAGIC) return null
            return try {
                ControlMessage(Type.valueOf(parts[1]), parts[2], parts[3])
            } catch (unknownType: IllegalArgumentException) {
                null
            }
        }
    }
}
