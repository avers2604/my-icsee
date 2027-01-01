package myicsee.app.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteReadinessTest {
    @Test fun requiresAnExactSavedBindingAndRoute() {
        val id = "a".repeat(16)
        val link = CloudLink.create(id, 0, true)
        val other = CloudLink.create(id, 1, true)
        val off = CloudLink.create(id, 0, false)
        fun status(stored: CloudLink? = link, entered: CloudLink? = link, integrated: Boolean = true,
                   vpn: Boolean = false, local: Boolean = false, internet: Boolean = true) =
            RemoteReadiness.evaluate(integrated, vpn, stored, entered, local, internet)
        assertEquals(RemoteReadiness.READY, status())
        assertEquals(RemoteReadiness.DISABLED, status(integrated = false))
        assertEquals(RemoteReadiness.VPN, status(vpn = true))
        assertEquals(RemoteReadiness.MISSING, status(entered = other))
        assertEquals(RemoteReadiness.MISSING, status(stored = null))
        assertEquals(RemoteReadiness.MISSING, status(entered = CloudLink.create("b".repeat(16), 0, true)))
        assertEquals(RemoteReadiness.NO_CONSENT, status(off, off))
        assertEquals(RemoteReadiness.LOCAL, status(local = true))
        assertEquals(RemoteReadiness.OFFLINE, status(internet = false))
    }
}
