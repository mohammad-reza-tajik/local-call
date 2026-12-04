package com.localcall.network

import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.UnknownHostException

object NetworkUtils {

    /**
     * Every IPv4 broadcast address reachable from this device. Walking the interfaces (instead of
     * only using 255.255.255.255) makes discovery work both on a normal Wi-Fi network and when
     * this phone is the hotspot host.
     */
    fun broadcastAddresses(): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (address in ni.interfaceAddresses) {
                    val broadcast = address.broadcast
                    if (broadcast != null) result.add(broadcast)
                }
            }
        } catch (ignored: SocketException) {
            // Fall through to the limited broadcast address below.
        }
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (ignored: UnknownHostException) {
            // Cannot happen for a literal address.
        }
        return ArrayList(result)
    }
}
