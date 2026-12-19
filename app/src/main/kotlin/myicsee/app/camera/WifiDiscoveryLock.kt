package myicsee.app.camera

import android.content.Context
import android.net.wifi.WifiManager

/** Keep the receive filter relaxed only for a user-requested search. */
internal class WifiDiscoveryLock(
    context: Context,
) : AutoCloseable {
    private val lock =
        try {
            context.applicationContext
                .getSystemService(WifiManager::class.java)
                ?.createMulticastLock("myicsee:discovery")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        } catch (_: RuntimeException) {
            // Ethernet can still receive unicast replies when Wi-Fi service is unavailable.
            null
        }

    override fun close() {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (_: RuntimeException) {
            // A Wi-Fi service restart at the end must not discard collected replies.
        }
    }
}
