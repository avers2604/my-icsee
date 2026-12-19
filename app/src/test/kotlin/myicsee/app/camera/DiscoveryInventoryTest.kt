package myicsee.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Synthetic replies only, no network I/O. */
class DiscoveryInventoryTest {
    private val id = OnvifDiscoveryCodec.messageId()
    private val primary = "192.168.8.22"
    private val secondary = "192.168.8.23"

    private fun reply(addresses: List<String>): ByteArray =
        """
        <s:Envelope xmlns:s="${OnvifDiscoveryCodec.SOAP}" xmlns:a="${OnvifDiscoveryCodec.ADDR}"
                    xmlns:d="${OnvifDiscoveryCodec.DISC}">
        <s:Header><a:RelatesTo>$id</a:RelatesTo><a:Action>${OnvifDiscoveryCodec.DISC}/ProbeMatches</a:Action></s:Header>
        <s:Body><d:ProbeMatches><d:ProbeMatch><d:XAddrs>${addresses.joinToString(" ")}</d:XAddrs>
        </d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>
        """.trimIndent().toByteArray()

    private fun xm(advertised: String): ByteArray {
        val json = """{"Ret":100,"NetCommon":{"HostIP":"$advertised","TCPPort":34567}}""".toByteArray()
        return ByteBuffer
            .allocate(20 + json.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(0, -1)
            .putShort(14, 1531)
            .putInt(16, json.size)
            .apply { position(20) }
            .put(json)
            .array()
    }

    private fun record(
        inventory: DiscoveryInventory,
        addresses: List<String>,
    ) {
        val message = reply(addresses)
        inventory.onvif(message, message.size, InetAddress.getByName(primary), setOf(id), id)
    }

    @Test
    fun manyAliasesCannotHideSecondXmCamera() {
        val devices = DiscoveryInventory()
        repeat(2) { group ->
            record(devices, List(8) { "http://$primary:${8100 + group * 8 + it}/onvif/device_service" })
        }
        assertFalse(devices.full)
        val packet = xm(secondary)
        repeat(2) { devices.xm(packet, packet.size, InetAddress.getByName(secondary)) }
        val visible = devices.results()
        assertEquals(OnvifDiscovery.MAX_RESULTS, visible.size)
        assertEquals(listOf(primary, secondary), visible.take(2).map { it.host })
        assertEquals(2, devices.responders)
        assertEquals(1, devices.onvifVerified)
        assertEquals(1, devices.xmVerified)
        assertTrue(visible[1].deviceService.isEmpty())
        assertFalse(visible[1].needsConfirmation)
        assertEquals(visible.size, visible.distinctBy { it.deviceService }.size)
    }

    @Test
    fun generalReplyFiltersUnrelatedServicesBeforeApplyingLimit() {
        val devices = DiscoveryInventory()
        val target = "http://$primary:8899/onvif/device_service"
        record(devices, List(8) { "http://$primary/other$it" } + target)
        assertEquals(target, devices.results().single().deviceService)
    }

    @Test
    fun unconfirmedHostUsesOnlySourceAndIsUpgradedByCorrelatedService() {
        val devices = DiscoveryInventory()
        val packet = xm(secondary)
        devices.xm(packet, packet.size, InetAddress.getByName(primary))
        assertEquals(primary, devices.results().single().host)
        assertTrue(devices.results().single().needsConfirmation)
        record(devices, listOf("http://$primary/onvif"))
        assertFalse(devices.results().single().needsConfirmation)
        assertEquals(1, devices.responders)
    }

    @Test
    fun wifiSourceMustBeUsableForItsPrefix() {
        val network = InetAddress.getByName("192.168.8.0")
        assertFalse(WifiRoute.accepts("wlan0", network, 24, 0, true))
        assertTrue(WifiRoute.accepts("wlan0", network, 16, 0, true))
        assertFalse(WifiRoute.accepts("wlan0", InetAddress.getByName("192.168.8.255"), 24, 0, true))
    }
}
