package myicsee.app.camera;

import android.content.Context;
import android.net.wifi.WifiManager;

/** Limit Android's receive-filter exception to the explicitly requested search. */
final class WifiDiscoveryLock implements AutoCloseable {
    private WifiManager.MulticastLock lock;

    WifiDiscoveryLock(Context context) {
        try {
            WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
            if (wifi != null) {
                lock = wifi.createMulticastLock("myicsee:discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (RuntimeException unavailable) {
            // Wi-Fi services can be absent on Ethernet devices. Unicast replies can still work.
            lock = null;
        }
    }

    @Override public void close() {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (RuntimeException unavailable) {
            // A Wi-Fi service restart at the end of discovery must not discard replies.
        }
    }
}
