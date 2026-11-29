package com.localcall.network;

import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class NetworkUtils {

    private NetworkUtils() {}

    /**
     * Every IPv4 broadcast address reachable from this device. Walking the interfaces (instead of
     * only using 255.255.255.255) makes discovery work both on a normal Wi-Fi network and when
     * this phone is the hotspot host.
     */
    public static List<InetAddress> broadcastAddresses() {
        Set<InetAddress> result = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress address : ni.getInterfaceAddresses()) {
                    InetAddress broadcast = address.getBroadcast();
                    if (broadcast != null) result.add(broadcast);
                }
            }
        } catch (SocketException ignored) {
            // Fall through to the limited broadcast address below.
        }
        try {
            result.add(InetAddress.getByName("255.255.255.255"));
        } catch (UnknownHostException ignored) {
            // Cannot happen for a literal address.
        }
        return new ArrayList<>(result);
    }
}
