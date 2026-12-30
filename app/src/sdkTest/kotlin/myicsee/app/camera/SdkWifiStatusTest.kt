package myicsee.app.camera

import myicsee.app.R
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SdkWifiStatusTest {
    private fun read(data: String): SdkSnapshot {
        val raw = JSONObject().put("Name", "WifiRouteInfo").put("Ret", 100)
            .put("WifiRouteInfo", JSONObject(data))
        return checkNotNull(SdkSnapshot.read(SdkSection.ROUTE, 1, raw.toString()))
    }

    @Test fun statusIsReadOnlyAndNeverRetainsOrRendersAddressesOrCredentials() {
        val state = read("""{"WlanStatus":true,"Eth0Status":false,"SignalLevel":71,
            "WlanMac":"hidden","Keys":"hidden","SSID":"hidden","Route":"hidden"}""")
        assertTrue(state.fields(null).isEmpty())
        assertFalse(state.data.toString().contains("hidden"))
        assertEquals(
            listOf(R.string.route22_wifi to "✓", R.string.sdk24_cable to "−", R.string.sdk24_signal to "71"),
            state.observations(),
        )
    }

    @Test fun unknownDataAndStaleOrOutOfRangeRadioStrengthAreOmitted() {
        assertTrue(read("""{"WlanStatus":"bad","SignalLevel":33,"Eth0Status":3}""").observations().isEmpty())
        assertEquals(1, read("""{"WlanStatus":false,"SignalLevel":90}""").observations().size)
        assertEquals(1, read("""{"WlanStatus":true,"SignalLevel":101}""").observations().size)
    }
}
