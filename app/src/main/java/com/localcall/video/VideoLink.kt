package com.localcall.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Carries JPEG frames both ways over TCP. Only the newest unsent frame is kept, so video never lags behind. */
class VideoLink(private val isServer: Boolean, private val peer: InetAddress) {

    /** A frame from the other side and its clockwise rotation; null when their camera is off. */
    @Volatile
    var onFrame: ((Bitmap?, Int) -> Unit)? = null

    private class Frame(val jpeg: ByteArray, val rotation: Int)

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    private var pending: Frame? = null

    @Volatile
    private var closed = false

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var server: ServerSocket? = null

    fun start() {
        Thread({ run() }, "video-link").start()
    }

    /** An empty array tells the other side that the camera is off. */
    fun send(jpeg: ByteArray, rotation: Int) {
        synchronized(lock) {
            pending = Frame(jpeg, rotation)
            lock.notifyAll()
        }
    }

    fun close() {
        closed = true
        onFrame = null
        try {
            server?.close()
            socket?.close()
        } catch (ignored: IOException) {
        }
        synchronized(lock) { lock.notifyAll() }
    }

    private fun run() {
        while (!closed) {
            try {
                val s = connect()
                socket = s
                if (closed) s.close() else receive(s)
            } catch (e: IOException) {
                // Not connected yet, or the link dropped: try again.
            }
            try {
                socket?.close()
            } catch (ignored: IOException) {
            }
            onFrame?.invoke(null, 0)
            if (!closed) {
                try {
                    Thread.sleep(300)
                } catch (e: InterruptedException) {
                    return
                }
            }
        }
        try {
            server?.close()
        } catch (ignored: IOException) {
        }
    }

    @Throws(IOException::class)
    private fun connect(): Socket {
        if (!isServer) {
            val s = Socket()
            try {
                s.receiveBufferSize = BUFFER
                s.connect(InetSocketAddress(peer, PORT), 2000)
            } catch (e: IOException) {
                s.close()
                throw e
            }
            return s
        }
        var listening = server
        if (listening == null || listening.isClosed) {
            listening = ServerSocket()
            server = listening
            listening.reuseAddress = true
            listening.receiveBufferSize = BUFFER
            try {
                listening.bind(InetSocketAddress(PORT))
            } catch (e: IOException) {
                listening.close()
                throw e
            }
            listening.soTimeout = 1000
        }
        if (closed) throw IOException("Closed")
        val s = listening.accept()
        if (s.inetAddress != peer) {
            s.close()
            throw IOException("Unexpected address")
        }
        return s
    }

    @Throws(IOException::class)
    private fun receive(s: Socket) {
        s.tcpNoDelay = true
        s.sendBufferSize = BUFFER
        val input = DataInputStream(BufferedInputStream(s.getInputStream(), BUFFER))
        val output = DataOutputStream(s.getOutputStream())
        Thread({ write(s, output) }, "video-write").start()
        var data = ByteArray(BUFFER)
        while (!closed) {
            val rotation = input.readInt()
            val length = input.readInt()
            if (length < 0 || length > MAX_FRAME) throw IOException("Bad frame")
            if (length > data.size) data = ByteArray(length)
            input.readFully(data, 0, length)
            val bitmap = if (length == 0) null else BitmapFactory.decodeByteArray(data, 0, length)
            onFrame?.invoke(bitmap, rotation)
        }
    }

    private fun write(s: Socket, output: DataOutputStream) {
        try {
            while (!closed && !s.isClosed) {
                val frame = synchronized(lock) {
                    if (pending == null) lock.wait(300)
                    pending.also { pending = null }
                } ?: continue
                output.writeInt(frame.rotation)
                output.writeInt(frame.jpeg.size)
                output.write(frame.jpeg)
            }
        } catch (e: IOException) {
            try {
                s.close()
            } catch (ignored: IOException) {
            }
        } catch (ignored: InterruptedException) {
        }
    }

    private companion object {
        const val PORT = 47477
        const val BUFFER = 64 * 1024
        const val MAX_FRAME = 1024 * 1024
    }
}
