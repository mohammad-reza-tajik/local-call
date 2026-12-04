package com.localcall.audio

import android.os.SystemClock
import com.localcall.network.NetworkConfig
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Full-duplex voice with one peer over UDP.
 *
 * Packet layout: 2-byte big-endian sequence number, then 16-bit PCM. A packet with no PCM is a
 * keep-alive (sent while muted) so the other side can tell the link is still up.
 */
class VoiceStream(private val remote: InetAddress, private val failureListener: FailureListener) {

    fun interface FailureListener {
        /** Called from a background thread, at most while the stream is running. */
        fun onFailure(stream: VoiceStream, error: Exception)
    }

    private val mic = MicCapture()

    @Volatile
    private var running = false

    @Volatile
    var muted = false

    /** Last time any packet from the peer arrived ([SystemClock.elapsedRealtime]). */
    @Volatile
    var lastHeardAt = SystemClock.elapsedRealtime()
        private set

    private var socket: DatagramSocket? = null
    private var sequence = 0 // Only touched by the mic thread.

    /** Opens the audio port and starts sending and receiving. Throws [IOException] if the port is busy. */
    @Throws(IOException::class)
    fun start() {
        val s = DatagramSocket(null)
        try {
            s.reuseAddress = true
            s.soTimeout = RECEIVE_TIMEOUT_MS
            s.bind(InetSocketAddress(NetworkConfig.AUDIO_PORT))
        } catch (e: IOException) {
            s.close()
            throw e
        }
        socket = s
        running = true

        val receiver = Thread({ receiveLoop(s) }, "voice-rx")
        receiver.isDaemon = true
        receiver.start()

        mic.start({ pcm, length -> sendFrame(pcm, length) }, { error -> fail(error) })
    }

    fun stop() {
        running = false
        mic.stop()
        socket?.close()
    }

    private fun sendFrame(pcm: ByteArray, length: Int) {
        val s = socket
        if (!running || s == null) return

        val payload = if (muted) 0 else length
        val data = ByteArray(HEADER_BYTES + payload)
        data[0] = (sequence shr 8).toByte()
        data[1] = sequence.toByte()
        System.arraycopy(pcm, 0, data, HEADER_BYTES, payload)
        try {
            s.send(DatagramPacket(data, data.size, remote, NetworkConfig.AUDIO_PORT))
        } catch (ignored: IOException) {
            // Brief network hiccup: drop the frame; the watchdog handles a real outage.
        }
        sequence = (sequence + 1) and 0xFFFF
    }

    private fun receiveLoop(s: DatagramSocket) {
        val player = SpeakerPlayer()
        try {
            player.start()
        } catch (e: RuntimeException) {
            fail(e)
            return
        }

        val buffer = ByteArray(HEADER_BYTES + AudioConfig.FRAME_BYTES * 2)
        val packet = DatagramPacket(buffer, buffer.size)
        var lastSequence = -1
        try {
            while (running) {
                packet.length = buffer.size
                try {
                    s.receive(packet)
                } catch (timeout: SocketTimeoutException) {
                    continue
                } catch (e: IOException) {
                    if (running) fail(e)
                    break
                }
                if (remote != packet.address) continue
                lastHeardAt = SystemClock.elapsedRealtime()

                val pcmLength = packet.length - HEADER_BYTES
                if (pcmLength <= 0) continue
                val seq = ((buffer[0].toInt() and 0xFF) shl 8) or (buffer[1].toInt() and 0xFF)
                if (isStale(seq, lastSequence)) continue
                lastSequence = seq
                player.write(buffer, HEADER_BYTES, pcmLength)
            }
        } finally {
            player.release()
        }
    }

    private fun fail(error: Exception) {
        if (running) failureListener.onFailure(this, error)
    }

    private companion object {
        const val HEADER_BYTES = 2
        const val RECEIVE_TIMEOUT_MS = 200

        /** True for duplicates and packets that arrived after a newer one (16-bit wraparound aware). */
        fun isStale(sequence: Int, last: Int): Boolean {
            if (last < 0) return false
            val diff = (sequence - last) and 0xFFFF
            return diff == 0 || diff > 0x8000
        }
    }
}
