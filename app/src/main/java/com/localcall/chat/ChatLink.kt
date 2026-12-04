package com.localcall.chat

/** State of the TCP link that carries messages and files for the current call. */
enum class ChatLink {
    CONNECTING,
    CONNECTED,

    /** Could not connect for a while (for example the other side has no chat). Retrying continues. */
    UNAVAILABLE,
}
