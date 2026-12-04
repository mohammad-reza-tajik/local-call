package com.localcall.chat

import java.io.InputStream

/** A file the user picked to send, already opened. The chat session closes the stream. */
interface FileSource {

    val name: String

    /** Size in bytes, or a value of zero or less if the provider did not say. */
    val size: Long

    fun stream(): InputStream
}
