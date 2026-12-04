package com.localcall.network

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * One UDP socket shared by discovery and call signaling. Messages are delivered to the listener
 * on a background thread.
 */
class ControlChannel(private val listener: Listener) {

    fun interface Listener {
        fun onMessage(message: ControlMessage, from: InetAddress)
    }

    @Volatile
    private var socket: DatagramSocket? = null

    /** Throws [IOException] if the port cannot be opened. */
    @Synchronized
    @Throws(IOException::class)
    fun start() {
        if (socket != null) return
        val s = DatagramSocket(null)
        try {
            s.reuseAddress = true
            s.broadcast = true
            s.bind(InetSocketAddress(NetworkConfig.CONTROL_PORT))
        } catch (e: IOException) {
            s.close()
            throw e
        }
        socket = s
        val thread = Thread({ receiveLoop(s) }, "control-rx")
        thread.isDaemon = true
        thread.start()
    }

    @Synchronized
    fun stop() {
        val s = socket
        socket = null
        s?.close()
    }

    fun send(message: ControlMessage, to: InetAddress) {
        val s = socket ?: return
        val data = message.encode()
        try {
            s.send(DatagramPacket(data, data.size, to, NetworkConfig.CONTROL_PORT))
        } catch (ignored: IOException) {
            // Transient network error; callers retry where it matters.
        }
    }

    fun broadcast(message: ControlMessage) {
        for (address in NetworkUtils.broadcastAddresses()) send(message, address)
    }

    private fun receiveLoop(s: DatagramSocket) {
        val buffer = ByteArray(512)
        val packet = DatagramPacket(buffer, buffer.size)
        while (!s.isClosed) {
            try {
                packet.length = buffer.size
                s.receive(packet)
                val message = ControlMessage.decode(packet.data, packet.length)
                if (message != null) listener.onMessage(message, packet.address)
            } catch (e: IOException) {
                if (s.isClosed) break
            }
        }
    }
}
