package com.localcall.chat

/** Immutable snapshot of one chat bubble. Updates produce a new snapshot with the same key. */
class ChatMessage private constructor(
    val key: Long,
    val outgoing: Boolean,
    val kind: Kind,
    val time: Long,
    val status: Status,
    /** TEXT only. */
    val text: String?,
    /** FILE only. */
    val fileName: String?,
    val fileSize: Long,
    val transferred: Long,
    /** Where a received file was stored; null until the transfer is complete. */
    val filePath: String?,
) {

    enum class Kind { TEXT, FILE }

    enum class Status { QUEUED, TRANSFERRING, DONE, FAILED, CANCELLED }

    /** True while the message can still change: waiting to go out, or mid-transfer. */
    val isActive: Boolean
        get() = status == Status.QUEUED || status == Status.TRANSFERRING

    /** Transfer progress from 0 to 100. */
    fun percent(): Int {
        if (fileSize <= 0) return if (status == Status.DONE) 100 else 0
        val percent = transferred * 100 / fileSize
        return maxOf(0L, minOf(100L, percent)).toInt()
    }

    internal fun withStatus(newStatus: Status) =
        ChatMessage(key, outgoing, kind, time, newStatus, text, fileName, fileSize, transferred, filePath)

    internal fun withProgress(bytes: Long) =
        ChatMessage(key, outgoing, kind, time, status, text, fileName, fileSize, bytes, filePath)

    internal fun withDone(path: String?) =
        ChatMessage(key, outgoing, kind, time, Status.DONE, text, fileName, fileSize, fileSize, path)

    internal companion object {
        fun text(key: Long, outgoing: Boolean, text: String, status: Status, time: Long) =
            ChatMessage(key, outgoing, Kind.TEXT, time, status, text, null, 0, 0, null)

        fun file(key: Long, outgoing: Boolean, name: String, size: Long, status: Status, time: Long) =
            ChatMessage(key, outgoing, Kind.FILE, time, status, null, name, size, 0, null)
    }
}
