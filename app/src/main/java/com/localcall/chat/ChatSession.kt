package com.localcall.chat

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.LinkedList

/**
 * Text and file chat with the other side of one call, over a TCP link next to the voice stream.
 *
 * One side listens and the other connects (the smaller device id listens), so both sides agree
 * without negotiating. The link reconnects by itself if it drops. Texts are acknowledged and resent
 * after a reconnect, so none are lost. A file in flight when the link drops fails and can be sent
 * again.
 *
 * This class has no Android dependencies. Listener callbacks arrive on background threads.
 */
class ChatSession(
    private val myId: String,
    private val peerId: String,
    private val peerAddress: InetAddress,
    private val receiveDir: File,
    private val tempDir: File,
    private val port: Int,
    private val listener: Listener,
    history: List<ChatMessage> = emptyList(),
) {

    interface Listener {
        /** A message appeared ([added]) or changed (progress, delivered, failed...). */
        fun onMessage(message: ChatMessage, added: Boolean)

        fun onLink(link: ChatLink)
    }

    private val isServer = myId < peerId

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()

    // Everything below is guarded by lock.
    private val messages = LinkedHashMap<Long, ChatMessage>()
    private val controlQueue = LinkedList<Frame>()
    private val awaitingAck = LinkedHashMap<Int, Frame>()
    private val fileQueue = LinkedList<OutFile>()
    private val seenTextIds = HashSet<Int>()
    private var current: OutFile? = null
    private var conn: Conn? = null
    private var serverSocket: ServerSocket? = null
    private var connecting: Socket? = null
    private var link = ChatLink.CONNECTING
    private var closed = false
    // Time based, so a reopened chat never reuses an id the other phone has already seen.
    private var nextKey = System.currentTimeMillis()

    init {
        for (old in history) messages[old.key] = old
    }

    // region Public API (any thread)

    fun start() {
        val thread = Thread({ linkLoop() }, "chat-link")
        thread.isDaemon = true
        thread.start()
    }

    /** Stops everything. Safe to call more than once. */
    fun close() {
        var c: Conn? = null
        var server: ServerSocket? = null
        var pending: Socket? = null
        val toClose = ArrayList<OutFile>()
        synchronized(lock) {
            if (closed) return
            closed = true
            c = conn
            server = serverSocket
            pending = connecting
            current?.let { toClose.add(it) }
            toClose.addAll(fileQueue)
            fileQueue.clear()
            lock.notifyAll()
        }
        c?.close()
        closeQuietly(server)
        closeQuietly(pending)
        for (file in toClose) closeFile(file)
    }

    fun snapshot(): List<ChatMessage> = synchronized(lock) { ArrayList(messages.values) }

    fun sendText(raw: String?) {
        var text = raw?.trim() ?: ""
        if (text.isEmpty()) return
        if (text.length > MAX_TEXT_CHARS) text = text.substring(0, MAX_TEXT_CHARS)

        val message = synchronized(lock) {
            if (closed) return
            val key = nextKey++
            val created = ChatMessage.text(key, true, text, ChatMessage.Status.QUEUED, System.currentTimeMillis())
            messages[key] = created
            controlQueue.add(Frame(T_TEXT, key.toInt(), key, text))
            lock.notifyAll()
            created
        }
        listener.onMessage(message, true)
    }

    /**
     * Queues a file. May block while copying when the provider did not report a size, so call it
     * from a background thread. The session takes over the source's stream and closes it.
     */
    fun sendFile(source: FileSource) {
        val name = FileStore.sanitize(source.name)
        var size = source.size
        var input = source.stream()
        var temp: File? = null
        try {
            if (size <= 0) {
                val spooled = spool(input)
                temp = spooled
                closeQuietly(input)
                input = FileInputStream(spooled)
                size = spooled.length()
            }
            if (size > MAX_FILE_BYTES) throw IOException("File too large")
        } catch (e: IOException) {
            closeQuietly(input)
            temp?.delete()
            sendFileFailed(name)
            return
        }

        var message: ChatMessage? = null
        val fileSize = size
        val fileInput = input
        val fileTemp = temp
        synchronized(lock) {
            if (!closed) {
                val key = nextKey++
                val file = OutFile(key, name, fileSize, fileInput, fileTemp)
                message = ChatMessage.file(key, true, name, fileSize, ChatMessage.Status.QUEUED, System.currentTimeMillis())
                messages[key] = message!!
                fileQueue.add(file)
                lock.notifyAll()
            }
        }
        val added = message
        if (added != null) {
            listener.onMessage(added, true)
        } else { // The session was closed while we were preparing the file.
            closeQuietly(fileInput)
            fileTemp?.delete()
        }
    }

    /** Shows a failed outgoing file, for example when the picked file could not be opened. */
    fun sendFileFailed(name: String) {
        val message = synchronized(lock) {
            if (closed) return
            val key = nextKey++
            val created = ChatMessage.file(
                key, true, FileStore.sanitize(name), 0, ChatMessage.Status.FAILED, System.currentTimeMillis(),
            )
            messages[key] = created
            created
        }
        listener.onMessage(message, true)
    }

    /** Cancels an outgoing file that is waiting or being sent. Does nothing for other messages. */
    fun cancel(key: Long) {
        var removed: OutFile? = null
        synchronized(lock) {
            val running = current
            if (running != null && running.key == key) {
                running.cancelled = true
                lock.notifyAll()
                return
            }
            removed = fileQueue.firstOrNull { it.key == key }
            removed?.let { fileQueue.remove(it) }
        }
        val file = removed
        if (file != null) {
            closeFile(file)
            setStatus(file.key, ChatMessage.Status.CANCELLED)
        }
    }

    // endregion

    // region Connection management (link thread)

    private fun linkLoop() {
        var waitingSince = System.currentTimeMillis()
        var unavailableReported = false
        try {
            while (!isClosed()) {
                val c = if (isServer) acceptOnce() else connectOnce()
                if (c == null) {
                    if (!unavailableReported && System.currentTimeMillis() - waitingSince >= UNAVAILABLE_AFTER_MS) {
                        unavailableReported = true
                        setLink(ChatLink.UNAVAILABLE)
                    }
                    continue
                }
                unavailableReported = false
                runConnection(c)
                waitingSince = System.currentTimeMillis()
                if (!isClosed()) setLink(ChatLink.CONNECTING)
            }
        } finally {
            var server: ServerSocket? = null
            synchronized(lock) {
                server = serverSocket
                serverSocket = null
            }
            closeQuietly(server)
        }
    }

    /** Waits up to a second for the peer to connect. Returns the link, or null to try again. */
    private fun acceptOnce(): Conn? {
        val server = openServerSocket()
        if (server == null) {
            pause(RETRY_PAUSE_MS)
            return null
        }
        val socket: Socket = try {
            server.accept()
        } catch (timeout: SocketTimeoutException) {
            return null
        } catch (e: IOException) {
            synchronized(lock) {
                if (serverSocket === server) serverSocket = null
            }
            closeQuietly(server)
            pause(RETRY_PAUSE_MS)
            return null
        }
        try {
            // Only the other side of this call may connect.
            if (peerAddress != socket.inetAddress) throw IOException("Unexpected address")
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER_BYTES))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER_BYTES))
            if (MAGIC != input.readUTF() || peerId != input.readUTF()) throw IOException("Unexpected peer")
            output.writeUTF("OK")
            output.flush()
            return finishHandshake(socket, input, output)
        } catch (e: IOException) {
            closeQuietly(socket)
            return null
        }
    }

    private fun openServerSocket(): ServerSocket? {
        synchronized(lock) {
            if (closed) return null
            val existing = serverSocket
            if (existing != null) return existing
        }
        val server = try {
            ServerSocket()
        } catch (e: IOException) {
            return null
        }
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(port))
            server.soTimeout = ACCEPT_TIMEOUT_MS
        } catch (e: IOException) {
            closeQuietly(server)
            return null
        }
        synchronized(lock) {
            if (closed) {
                closeQuietly(server)
                return null
            }
            serverSocket = server
        }
        return server
    }

    /** One connection attempt. Returns the link, or null to try again. */
    private fun connectOnce(): Conn? {
        val socket = Socket()
        synchronized(lock) {
            if (closed) {
                closeQuietly(socket)
                return null
            }
            connecting = socket
        }
        try {
            socket.connect(InetSocketAddress(peerAddress, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER_BYTES))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER_BYTES))
            output.writeUTF(MAGIC)
            output.writeUTF(myId)
            output.flush()
            if (input.readUTF() != "OK") throw IOException("Handshake rejected")
            return finishHandshake(socket, input, output)
        } catch (e: IOException) {
            closeQuietly(socket)
            pause(RETRY_PAUSE_MS)
            return null
        } finally {
            synchronized(lock) {
                if (connecting === socket) connecting = null
            }
        }
    }

    @Throws(IOException::class)
    private fun finishHandshake(socket: Socket, input: DataInputStream, output: DataOutputStream): Conn {
        socket.soTimeout = 0
        socket.tcpNoDelay = true
        socket.keepAlive = true
        return Conn(socket, input, output)
    }

    /** Runs one established connection until it ends. */
    private fun runConnection(c: Conn) {
        synchronized(lock) {
            if (closed) {
                c.close()
                return
            }
            conn = c
        }
        setLink(ChatLink.CONNECTED)

        val writer = Thread({ writerLoop(c) }, "chat-write")
        writer.isDaemon = true
        writer.start()

        try {
            readerLoop(c)
        } catch (linkDropped: Exception) {
            // The cleanup below runs; a new connection is attempted afterwards.
        } finally {
            c.close()
            synchronized(lock) {
                if (conn === c) conn = null
                lock.notifyAll()
            }
            try {
                writer.join(2_000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            recoverAfterDrop()
        }
    }

    /**
     * After a connection ends: fail the file that was mid-flight, and put texts that were never
     * acknowledged back in the queue so they are sent again on the next connection.
     */
    private fun recoverAfterDrop() {
        var failed: OutFile? = null
        synchronized(lock) {
            val running = current
            if (running != null && running.startSent) {
                failed = running
                current = null
            }
            // ACKs and rejections belong to the old connection.
            controlQueue.removeAll { it.type != T_TEXT }
            val unacknowledged = ArrayList(awaitingAck.values)
            awaitingAck.clear()
            for (i in unacknowledged.indices.reversed()) controlQueue.addFirst(unacknowledged[i])
        }
        val file = failed
        if (file != null) {
            closeFile(file)
            setStatus(file.key, ChatMessage.Status.FAILED)
        }
    }

    // endregion

    // region Reading (link thread)

    @Throws(IOException::class)
    private fun readerLoop(c: Conn) {
        val incoming = HashMap<Int, InFile>()
        val buffer = ByteArray(MAX_CHUNK_BYTES)
        try {
            while (true) {
                val type = c.input.readUnsignedByte() // EOFException when the peer closes.
                val id = c.input.readInt()
                when (type) {
                    T_TEXT -> onText(id, c.input.readUTF())
                    T_ACK -> onAck(id)
                    T_FILE_START -> {
                        val name = c.input.readUTF()
                        val size = c.input.readLong()
                        val previous = incoming.remove(id)
                        if (previous != null) failIncoming(previous)
                        incoming[id] = startIncoming(id, name, size)
                    }
                    T_FILE_CHUNK -> onChunk(c, incoming, id, buffer)
                    T_FILE_END -> onFileEnd(incoming.remove(id))
                    T_FILE_CANCEL -> {
                        val file = incoming.remove(id)
                        if (file != null) {
                            closeQuietly(file.out)
                            file.file?.delete()
                            if (!file.rejected) setStatus(file.key, ChatMessage.Status.CANCELLED)
                        }
                    }
                    T_FILE_REJECT -> onRejected(id)
                    else -> throw IOException("Unknown frame $type")
                }
            }
        } finally {
            for (file in incoming.values) failIncoming(file)
            incoming.clear()
        }
    }

    private fun onText(id: Int, text: String) {
        if (text.length > MAX_TEXT_CHARS * 2) return
        var message: ChatMessage? = null
        synchronized(lock) {
            if (seenTextIds.add(id)) {
                val key = nextKey++
                val created = ChatMessage.text(key, false, text, ChatMessage.Status.DONE, System.currentTimeMillis())
                messages[key] = created
                message = created
            }
            // Always acknowledge, even duplicates: the sender resends until it hears back.
            controlQueue.add(Frame(T_ACK, id, 0, null))
            lock.notifyAll()
        }
        val received = message
        if (received != null) listener.onMessage(received, true)
    }

    private fun onAck(id: Int) {
        val frame = synchronized(lock) { awaitingAck.remove(id) }
        if (frame != null) setStatus(frame.key, ChatMessage.Status.DONE)
    }

    private fun onRejected(id: Int) {
        synchronized(lock) {
            val running = current
            if (running != null && running.id == id) {
                running.cancelled = true
                running.rejectedByPeer = true
                lock.notifyAll()
            }
        }
    }

    private fun startIncoming(id: Int, requestedName: String, size: Long): InFile {
        val key = synchronized(lock) { nextKey++ }
        val file = InFile(id, key, size)
        var displayName = FileStore.sanitize(requestedName)
        var target: File? = null
        var accepted = false
        if (size in 0..MAX_FILE_BYTES) {
            try {
                val created = FileStore.newTarget(receiveDir, requestedName)
                target = created
                if (receiveDir.usableSpace >= size + FREE_SPACE_MARGIN) {
                    file.file = created
                    file.out = BufferedOutputStream(FileOutputStream(created), BUFFER_BYTES)
                    displayName = created.name
                    accepted = true
                } else {
                    created.delete()
                }
            } catch (e: IOException) {
                target?.delete()
            }
        }

        val message: ChatMessage
        if (accepted) {
            message = ChatMessage.file(
                key, false, displayName, size, ChatMessage.Status.TRANSFERRING, System.currentTimeMillis(),
            )
        } else {
            file.rejected = true
            message = ChatMessage.file(
                key, false, displayName, maxOf(size, 0L), ChatMessage.Status.FAILED, System.currentTimeMillis(),
            )
            queueControl(Frame(T_FILE_REJECT, id, 0, null))
        }
        synchronized(lock) {
            messages[key] = message
        }
        listener.onMessage(message, true)
        return file
    }

    @Throws(IOException::class)
    private fun onChunk(c: Conn, incoming: HashMap<Int, InFile>, id: Int, buffer: ByteArray) {
        val length = c.input.readInt()
        if (length <= 0 || length > MAX_CHUNK_BYTES) throw IOException("Bad chunk length")
        c.input.readFully(buffer, 0, length)

        val file = incoming[id]
        val out = file?.out
        if (file == null || file.rejected || out == null) return // Still draining a transfer we refused.

        file.received += length
        try {
            if (file.received > file.size) throw IOException("More data than announced")
            out.write(buffer, 0, length)
        } catch (e: IOException) { // For example the disk is full: drop this file, keep the link.
            incoming.remove(id)
            failIncoming(file)
            queueControl(Frame(T_FILE_REJECT, id, 0, null))
            return
        }
        val now = System.nanoTime()
        if (now - file.lastReport >= PROGRESS_INTERVAL_NS) {
            file.lastReport = now
            setProgress(file.key, file.received)
        }
    }

    private fun onFileEnd(file: InFile?) {
        if (file == null || file.rejected) return
        val target = file.file ?: return
        var complete = file.received == file.size
        try {
            file.out?.close()
        } catch (e: IOException) {
            complete = false
        }
        if (complete) {
            setDone(file.key, target.absolutePath)
        } else {
            target.delete()
            setStatus(file.key, ChatMessage.Status.FAILED)
        }
    }

    private fun failIncoming(file: InFile) {
        closeQuietly(file.out)
        file.file?.delete()
        if (!file.rejected) setStatus(file.key, ChatMessage.Status.FAILED)
    }

    // endregion

    // region Writing (writer thread)

    private fun writerLoop(c: Conn) {
        val buffer = ByteArray(CHUNK_BYTES)
        try {
            while (true) {
                var frame: Frame? = null
                var file: OutFile? = null
                synchronized(lock) {
                    while (true) {
                        if (closed || !c.alive) return
                        frame = controlQueue.poll()
                        if (frame != null) break
                        if (current == null) current = fileQueue.poll()
                        val running = current
                        if (running != null) {
                            file = running
                            break
                        }
                        lock.wait()
                    }
                }
                val controlFrame = frame
                val sending = file
                if (controlFrame != null) {
                    writeFrame(c, controlFrame)
                } else if (sending != null) {
                    stepFile(c, sending, buffer)
                }
            }
        } catch (e: IOException) {
            c.close()
            synchronized(lock) {
                lock.notifyAll()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            c.close()
        }
    }

    @Throws(IOException::class)
    private fun writeFrame(c: Conn, frame: Frame) {
        if (frame.type == T_TEXT) {
            // Registered before writing so an instant ACK cannot arrive first.
            synchronized(lock) {
                awaitingAck[frame.id] = frame
            }
        }
        val out = c.output
        out.writeByte(frame.type)
        out.writeInt(frame.id)
        if (frame.type == T_TEXT) out.writeUTF(frame.text)
        out.flush()
    }

    /** Does one small step for the file being sent: start, one chunk, end, or cancel. */
    @Throws(IOException::class)
    private fun stepFile(c: Conn, file: OutFile, buffer: ByteArray) {
        val out = c.output
        if (file.cancelled) {
            if (file.startSent && !file.rejectedByPeer) {
                out.writeByte(T_FILE_CANCEL)
                out.writeInt(file.id)
                out.flush()
            }
            finishOut(file, ChatMessage.Status.CANCELLED)
            return
        }
        if (!file.startSent) {
            out.writeByte(T_FILE_START)
            out.writeInt(file.id)
            out.writeUTF(file.name)
            out.writeLong(file.size)
            out.flush()
            file.startSent = true
            setStatus(file.key, ChatMessage.Status.TRANSFERRING)
            return
        }
        if (file.sent >= file.size) {
            out.writeByte(T_FILE_END)
            out.writeInt(file.id)
            out.flush()
            finishOut(file, ChatMessage.Status.DONE)
            return
        }

        val read = try {
            file.input.read(buffer, 0, minOf(buffer.size.toLong(), file.size - file.sent).toInt())
        } catch (unreadable: IOException) {
            -1
        }
        if (read <= 0) { // The file ended early or became unreadable.
            out.writeByte(T_FILE_CANCEL)
            out.writeInt(file.id)
            out.flush()
            finishOut(file, ChatMessage.Status.FAILED)
            return
        }
        out.writeByte(T_FILE_CHUNK)
        out.writeInt(file.id)
        out.writeInt(read)
        out.write(buffer, 0, read)
        out.flush()
        file.sent += read

        val now = System.nanoTime()
        if (now - file.lastReport >= PROGRESS_INTERVAL_NS) {
            file.lastReport = now
            setProgress(file.key, file.sent)
        }
    }

    private fun finishOut(file: OutFile, status: ChatMessage.Status) {
        closeFile(file)
        synchronized(lock) {
            if (current === file) current = null
        }
        if (status == ChatMessage.Status.DONE) {
            setDone(file.key, null)
        } else {
            setStatus(file.key, status)
        }
    }

    // endregion

    // region Helpers

    private fun queueControl(frame: Frame) {
        synchronized(lock) {
            controlQueue.add(frame)
            lock.notifyAll()
        }
    }

    private fun setStatus(key: Long, status: ChatMessage.Status) = update(key) { it.withStatus(status) }

    private fun setProgress(key: Long, bytes: Long) = update(key) { it.withProgress(bytes) }

    private fun setDone(key: Long, path: String?) = update(key) { it.withDone(path) }

    private inline fun update(key: Long, change: (ChatMessage) -> ChatMessage) {
        val updated = synchronized(lock) {
            val old = messages[key] ?: return
            val changed = change(old)
            messages[key] = changed
            changed
        }
        listener.onMessage(updated, false)
    }

    private fun setLink(newLink: ChatLink) {
        synchronized(lock) {
            if (link == newLink) return
            link = newLink
        }
        listener.onLink(newLink)
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private fun pause(millis: Long) {
        synchronized(lock) {
            if (closed) return
            try {
                lock.wait(millis)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun closeFile(file: OutFile) {
        closeQuietly(file.input)
        file.temp?.delete()
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (ignored: IOException) {
            // Nothing useful to do.
        }
    }

    @Throws(IOException::class)
    private fun spool(input: InputStream): File {
        if (!tempDir.isDirectory && !tempDir.mkdirs() && !tempDir.isDirectory) {
            throw IOException("No temp directory")
        }
        val temp = File.createTempFile("send", ".tmp", tempDir)
        try {
            val out = FileOutputStream(temp)
            try {
                val buffer = ByteArray(BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_FILE_BYTES) throw IOException("File too large")
                    out.write(buffer, 0, read)
                }
            } finally {
                out.close()
            }
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
        return temp
    }

    // endregion

    // region Small data holders

    /** A control frame waiting to be written: a text, an acknowledgement, or a rejection. */
    private class Frame(
        val type: Int,
        val id: Int,
        /** Message to update when a text is acknowledged. */
        val key: Long,
        val text: String?,
    )

    /** A file being sent. */
    private class OutFile(val key: Long, val name: String, val size: Long, val input: InputStream, val temp: File?) {
        val id = key.toInt()
        var sent = 0L
        var lastReport = 0L
        var startSent = false // Writer thread only.

        @Volatile
        var cancelled = false

        @Volatile
        var rejectedByPeer = false
    }

    /** A file being received. */
    private class InFile(val id: Int, val key: Long, val size: Long) {
        var file: File? = null
        var out: OutputStream? = null
        var received = 0L
        var lastReport = 0L
        var rejected = false
    }

    private class Conn(val socket: Socket, val input: DataInputStream, val output: DataOutputStream) {
        @Volatile
        var alive = true

        fun close() {
            alive = false
            try {
                socket.close()
            } catch (ignored: IOException) {
                // Already closed.
            }
        }
    }

    // endregion

    companion object {
        const val MAX_TEXT_CHARS = 2000
        const val MAX_FILE_BYTES = 64L * 1024 * 1024 * 1024

        private const val MAGIC = "LCCHAT2"

        // Frame types. After the type byte, every frame carries the sender's message id.
        private const val T_TEXT = 1 // id, utf text
        private const val T_ACK = 2 // id of a text we received
        private const val T_FILE_START = 3 // id, utf name, long size
        private const val T_FILE_CHUNK = 4 // id, int length, bytes
        private const val T_FILE_END = 5 // id
        private const val T_FILE_CANCEL = 6 // id: the sender gave up on its own file
        private const val T_FILE_REJECT = 7 // id: the receiver refuses or aborts the sender's file

        private const val CHUNK_BYTES = 256 * 1024
        private const val MAX_CHUNK_BYTES = 256 * 1024
        private const val BUFFER_BYTES = 32 * 1024
        private const val FREE_SPACE_MARGIN = 20L * 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val ACCEPT_TIMEOUT_MS = 1_000
        private const val RETRY_PAUSE_MS = 700L
        private const val UNAVAILABLE_AFTER_MS = 20_000L
        private const val PROGRESS_INTERVAL_NS = 100L * 1000 * 1000
    }
}
