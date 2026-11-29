package com.localcall.network;

import android.content.Context;
import android.net.wifi.WifiManager;

/**
 * Keeps the Wi-Fi radio awake and lets broadcast packets through while the app is talking to the
 * network. Some phones silently drop broadcasts without the multicast lock.
 */
@SuppressWarnings("deprecation")
public final class WifiLocks {

    private final WifiManager.MulticastLock multicast;
    private final WifiManager.WifiLock radio;

    public WifiLocks(Context context) {
        WifiManager wifi = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        multicast = wifi.createMulticastLock("localcall:multicast");
        multicast.setReferenceCounted(false);
        radio = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "localcall:radio");
        radio.setReferenceCounted(false);
    }

    public void acquire() {
        if (!multicast.isHeld()) multicast.acquire();
        if (!radio.isHeld()) radio.acquire();
    }

    public void release() {
        if (multicast.isHeld()) multicast.release();
        if (radio.isHeld()) radio.release();
    }
}
