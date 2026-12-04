package com.localcall.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.localcall.audio.AudioRouter
import com.localcall.audio.VoiceStream
import com.localcall.chat.ChatLink
import com.localcall.chat.ChatMessage
import com.localcall.chat.ChatSession
import com.localcall.chat.FileSource
import com.localcall.chat.FileStore
import com.localcall.data.IdentityRepository
import com.localcall.files.ReceivedFiles
import com.localcall.network.ControlChannel
import com.localcall.network.ControlMessage
import com.localcall.network.ControlMessage.Type
import com.localcall.network.NetworkConfig
import com.localcall.network.PeerDiscovery
import com.localcall.network.WifiLocks
import com.localcall.service.CallService
import java.io.IOException
import java.net.InetAddress

/**
 * Owns the whole call lifecycle: discovery, ringing, accepting, talking and hanging up.
 *
 * All state lives on one dedicated thread, so the state machine needs no locks. The public
 * methods are safe to call from any thread, and listener callbacks arrive on the main thread.
 */
class CallEngine(context: Context, private val identityRepository: IdentityRepository) {

    interface Listener {
        fun onPeersChanged(peers: List<Peer>)

        fun onCallStateChanged(state: CallState)

        fun onAudioOptionsChanged(muted: Boolean, speaker: Boolean)

        fun onNotice(notice: Notice)

        /** The whole chat, sent when the UI attaches and when a chat starts or ends. */
        fun onChatReset(messages: List<ChatMessage>, link: ChatLink, unread: Int)

        /** A chat message appeared or changed. */
        fun onChatMessage(message: ChatMessage, added: Boolean)

        fun onChatLink(link: ChatLink)

        /** Messages received while the chat screen was not open. */
        fun onChatUnread(unread: Int)
    }

    private val context: Context = context.applicationContext
    private val handler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())
    private val channel: ControlChannel
    private val discovery: PeerDiscovery
    private val router = AudioRouter(this.context)
    private val wifiLocks = WifiLocks(this.context)
    private val ringer = Ringer(this.context)

    @Volatile
    private var uiListener: Listener? = null

    // Everything below is touched only on the engine thread.
    private var state = CallState.idle()
    private var muted = false
    private var speaker = false
    private var appVisible = false
    private var networkRunning = false
    private var ringDeadline = 0L
    private var voice: VoiceStream? = null
    private var chatOpen = false
    private var unread = 0
    private var chatLink = ChatLink.CONNECTING

    /** Read from any thread (sending), written only on the engine thread. */
    @Volatile
    private var chat: ChatSession? = null

    init {
        val thread = HandlerThread("call-engine")
        thread.start()
        handler = Handler(thread.looper!!)

        channel = ControlChannel { message, from -> handler.post { onControl(message, from) } }
        discovery = PeerDiscovery(channel) { this.identityRepository.get() }
    }

    // region Public API

    /** The UI registers while on screen and gets the current state straight away. */
    fun setListener(listener: Listener?) {
        uiListener = listener
        if (listener != null) {
            handler.post {
                publishPeers()
                publishState()
                publishAudio()
                publishChatReset()
            }
        }
    }

    /** Discovery runs while the app is on screen, and for as long as a call is in progress. */
    fun setAppVisible(visible: Boolean) {
        handler.post {
            appVisible = visible
            syncNetwork()
        }
    }

    fun call(peer: Peer) {
        handler.post { startCall(peer) }
    }

    fun accept() {
        handler.post { acceptCall() }
    }

    /** Ends, cancels or declines the current call, whichever applies. */
    fun hangup() {
        handler.post { hangUpCall() }
    }

    fun setMuted(value: Boolean) {
        handler.post {
            muted = value
            voice?.muted = value
            publishAudio()
        }
    }

    fun setSpeaker(on: Boolean) {
        handler.post {
            speaker = on
            if (state.kind == CallState.Kind.ACTIVE) router.setSpeaker(on)
            publishAudio()
        }
    }

    // endregion

    // region Chat API

    /** Tells the engine whether the chat screen is showing, so it knows what counts as unread. */
    fun setChatOpen(open: Boolean) {
        handler.post {
            chatOpen = open
            if (open && unread != 0) {
                unread = 0
                publishUnread()
            }
        }
    }

    fun sendText(text: String) {
        chat?.sendText(text)
    }

    /**
     * Sends a file that is already open. Takes over the stream and always closes it. Safe from
     * any thread, and copies in the background when the size is unknown.
     */
    fun sendFile(source: FileSource) {
        val session = chat
        if (session == null) {
            try {
                source.stream().close()
            } catch (ignored: Exception) {
                // Nothing more to do.
            }
            return
        }
        val thread = Thread({ session.sendFile(source) }, "chat-send")
        thread.isDaemon = true
        thread.start()
    }

    /** Shows a failed file bubble, for example when the picked file could not be opened. */
    fun sendFileFailed(name: String) {
        chat?.sendFileFailed(name)
    }

    fun cancelTransfer(key: Long) {
        chat?.cancel(key)
    }

    // endregion

    // region Call lifecycle (engine thread)

    private fun startCall(peer: Peer) {
        if (!state.isIdle) return
        if (!hasMicPermission()) {
            notice(Notice.NO_PERMISSION)
            return
        }
        state = CallState.outgoing(peer)
        publishState()
        CallService.start(context)
        ringDeadline = SystemClock.elapsedRealtime() + RING_TIMEOUT_MS
        handler.post(ringTick)
    }

    private fun acceptCall() {
        if (state.kind != CallState.Kind.INCOMING) return
        val peer = state.peer ?: return
        if (!hasMicPermission()) {
            send(Type.REJECT, peer)
            finishCall(Notice.NO_PERMISSION)
            return
        }
        send(Type.ACCEPT, peer)
        CallService.start(context)
        startActive(peer)
    }

    private fun hangUpCall() {
        val peer = state.peer ?: return
        when (state.kind) {
            CallState.Kind.INCOMING -> send(Type.REJECT, peer)
            CallState.Kind.OUTGOING, CallState.Kind.ACTIVE -> sendBye(peer)
            CallState.Kind.IDLE -> return
        }
        finishCall(null)
    }

    private fun startActive(peer: Peer) {
        cancelTimers()
        ringer.stop()
        router.enterCallMode(speaker)

        val stream = VoiceStream(peer.address) { source, error -> handler.post { onVoiceFailure(source, error) } }
        stream.muted = muted
        voice = stream
        try {
            stream.start()
        } catch (e: IOException) {
            sendBye(peer)
            finishCall(Notice.NETWORK_ERROR)
            return
        }
        state = CallState.active(peer, SystemClock.elapsedRealtime())
        startChat(peer)
        publishState()
        handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
    }

    private fun finishCall(notice: Notice?) {
        cancelTimers()
        ringer.stop()
        val stream = voice
        if (stream != null) {
            stream.stop()
            voice = null
            router.exitCallMode()
        }
        muted = false
        speaker = false
        chatOpen = false
        stopChat()
        state = CallState.idle()
        CallService.stop(context)
        publishState()
        publishAudio()
        if (notice != null) notice(notice)
        syncNetwork()
    }

    private fun onVoiceFailure(source: VoiceStream, error: Exception) {
        if (source !== voice || state.kind != CallState.Kind.ACTIVE) return
        val peer = state.peer ?: return
        sendBye(peer)
        finishCall(if (error is IOException) Notice.NETWORK_ERROR else Notice.MIC_ERROR)
    }

    // endregion

    // region Chat (engine thread)

    /** Forwards session events to the engine thread, ignoring any from a session that has ended. */
    private inner class ChatEvents : ChatSession.Listener {
        var session: ChatSession? = null

        override fun onMessage(message: ChatMessage, added: Boolean) {
            handler.post {
                if (session !== chat) return@post
                if (added && !message.outgoing && !chatOpen) {
                    unread++
                    publishUnread()
                }
                publishChatMessage(message, added)
            }
        }

        override fun onLink(link: ChatLink) {
            handler.post {
                if (session !== chat) return@post
                chatLink = link
                publishChatLink()
            }
        }
    }

    private fun startChat(peer: Peer) {
        stopChat()
        val dir = ReceivedFiles.dir(context)
        FileStore.clear(dir) // Files from the previous call.
        dir.mkdirs()
        val events = ChatEvents()
        val session = ChatSession(
            identityRepository.get().id, peer.id, peer.address, dir, context.cacheDir,
            NetworkConfig.CHAT_PORT, events,
        )
        events.session = session
        chat = session
        unread = 0
        chatLink = ChatLink.CONNECTING
        session.start()
        publishChatReset()
    }

    private fun stopChat() {
        val session = chat ?: return
        chat = null
        session.close()
        unread = 0
        chatLink = ChatLink.CONNECTING
        publishChatReset()
    }

    // endregion

    // region Incoming messages (engine thread)

    private fun onControl(message: ControlMessage, from: InetAddress) {
        if (!networkRunning) return
        if (message.senderId == identityRepository.get().id) return // Our own broadcast.

        val sender = Peer(message.senderId, message.senderName, from, SystemClock.elapsedRealtime())
        when (message.type) {
            Type.HELLO -> if (discovery.handle(message, from)) publishPeers()
            Type.CALL -> onCallRequest(sender)
            Type.ACCEPT -> if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) startActive(sender)
            Type.REJECT -> if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) {
                finishCall(Notice.REJECTED)
            }
            Type.BYE -> if (state.involves(sender)) {
                finishCall(if (state.kind == CallState.Kind.INCOMING) Notice.MISSED else Notice.REMOTE_ENDED)
            }
        }
    }

    private fun onCallRequest(sender: Peer) {
        if (state.isIdle) {
            state = CallState.incoming(sender)
            publishState()
            ringer.start()
            handler.postDelayed(incomingTimeout, INCOMING_TIMEOUT_MS)
        } else if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) {
            // Both sides dialed each other at once: just connect.
            send(Type.ACCEPT, sender)
            startActive(sender)
        } else if (state.kind == CallState.Kind.ACTIVE && state.involves(sender)) {
            // Our ACCEPT was lost and the caller is still ringing: confirm again.
            send(Type.ACCEPT, sender)
        } else if (!state.involves(sender)) {
            send(Type.REJECT, sender) // Busy with someone else.
        }
        // Otherwise we are already ringing for this peer: nothing to do.
    }

    // endregion

    // region Timers (engine thread)

    private val discoveryTick = object : Runnable {
        override fun run() {
            discovery.announce()
            if (discovery.prune()) publishPeers()
            handler.postDelayed(this, DISCOVERY_INTERVAL_MS)
        }
    }

    /** While calling out: repeat the CALL message (UDP can drop it) until answered or timed out. */
    private val ringTick = object : Runnable {
        override fun run() {
            val peer = state.peer
            if (state.kind != CallState.Kind.OUTGOING || peer == null) return
            if (SystemClock.elapsedRealtime() >= ringDeadline) {
                sendBye(peer)
                finishCall(Notice.NO_ANSWER)
                return
            }
            send(Type.CALL, peer)
            handler.postDelayed(this, CALL_RETRY_MS)
        }
    }

    private val incomingTimeout = Runnable {
        if (state.kind == CallState.Kind.INCOMING) finishCall(Notice.MISSED)
    }

    /** While talking: hang up if the peer has gone silent (phone left Wi-Fi, app killed...). */
    private val watchdog = object : Runnable {
        override fun run() {
            val stream = voice
            if (state.kind != CallState.Kind.ACTIVE || stream == null) return
            if (SystemClock.elapsedRealtime() - stream.lastHeardAt > LOSS_TIMEOUT_MS) {
                finishCall(Notice.CONNECTION_LOST)
            } else {
                handler.postDelayed(this, WATCHDOG_INTERVAL_MS)
            }
        }
    }

    private fun cancelTimers() {
        handler.removeCallbacks(ringTick)
        handler.removeCallbacks(incomingTimeout)
        handler.removeCallbacks(watchdog)
    }

    // endregion

    // region Networking (engine thread)

    private fun syncNetwork() {
        if (appVisible || !state.isIdle) startNetwork() else stopNetwork()
    }

    private fun startNetwork() {
        if (networkRunning) return
        try {
            channel.start()
        } catch (e: IOException) {
            notice(Notice.NETWORK_ERROR)
            return
        }
        networkRunning = true
        wifiLocks.acquire()
        handler.post(discoveryTick)
    }

    private fun stopNetwork() {
        if (!networkRunning) return
        networkRunning = false
        handler.removeCallbacks(discoveryTick)
        channel.stop()
        if (discovery.clear()) publishPeers()
        wifiLocks.release()
    }

    private fun send(type: Type, peer: Peer) {
        val me = identityRepository.get()
        channel.send(ControlMessage(type, me.id, me.name), peer.address)
    }

    /** Sent a few times because UDP can drop packets; the peer's watchdog is the final fallback. */
    private fun sendBye(peer: Peer) {
        repeat(BYE_REPEATS) { send(Type.BYE, peer) }
    }

    // endregion

    // region Publishing to the UI (engine thread -> main thread)

    private fun publishPeers() {
        val peers = discovery.list()
        mainHandler.post { uiListener?.onPeersChanged(peers) }
    }

    private fun publishState() {
        val snapshot = state
        mainHandler.post { uiListener?.onCallStateChanged(snapshot) }
    }

    private fun publishAudio() {
        val m = muted
        val s = speaker
        mainHandler.post { uiListener?.onAudioOptionsChanged(m, s) }
    }

    private fun publishChatReset() {
        val messages = chat?.snapshot() ?: emptyList()
        val link = chatLink
        val count = unread
        mainHandler.post { uiListener?.onChatReset(messages, link, count) }
    }

    private fun publishChatMessage(message: ChatMessage, added: Boolean) {
        mainHandler.post { uiListener?.onChatMessage(message, added) }
    }

    private fun publishChatLink() {
        val link = chatLink
        mainHandler.post { uiListener?.onChatLink(link) }
    }

    private fun publishUnread() {
        val count = unread
        mainHandler.post { uiListener?.onChatUnread(count) }
    }

    private fun notice(notice: Notice) {
        mainHandler.post { uiListener?.onNotice(notice) }
    }

    // endregion

    private fun hasMicPermission(): Boolean =
        context.checkPermission(Manifest.permission.RECORD_AUDIO, Process.myPid(), Process.myUid()) ==
            PackageManager.PERMISSION_GRANTED

    private companion object {
        const val DISCOVERY_INTERVAL_MS = 2_000L
        const val RING_TIMEOUT_MS = 30_000L

        /** Slightly longer than the caller's, so the caller's hang-up arrives first and we show "missed". */
        const val INCOMING_TIMEOUT_MS = 35_000L
        const val CALL_RETRY_MS = 1_000L
        const val WATCHDOG_INTERVAL_MS = 1_000L
        const val LOSS_TIMEOUT_MS = 8_000L
        const val BYE_REPEATS = 3
    }
}
