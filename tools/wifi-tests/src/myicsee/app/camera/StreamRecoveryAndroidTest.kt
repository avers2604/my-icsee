@file:Suppress("DEPRECATION")

package myicsee.app.camera

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.view.View
import myicsee.app.R
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.util.ReflectionHelpers

/** Synthetic LAN. A held playback lease stops the test before a decoder or a socket can start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class StreamRecoveryAndroidTest {
    private val camera = checkNotNull(ManualConnection.profile("rtsp://192.168.8.23:554/1", "Test", "", ""))

    private fun wifi(host: Context): Network {
        val manager = shadowOf(checkNotNull(host.getSystemService(ConnectivityManager::class.java)))
        manager.setActiveNetworkInfo(null)
        manager.clearAllNetworks()
        val net = ShadowNetwork.newInstance(1)
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, 1, 0, true, true)
        manager.addNetwork(net, info)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        manager.setNetworkCapabilities(net, caps)
        val link = LinkProperties()
        val address = LinkAddress::class.java.getConstructor(String::class.java).newInstance("192.168.8.12/24")
        link.setLinkAddresses(listOf(address))
        manager.setLinkProperties(net, link)
        return net
    }

    @Test
    fun aStoppedCardCannotWakeOrRetryOnAnotherLink() {
        val app = RuntimeEnvironment.getApplication()
        wifi(app)
        val current = checkNotNull(StreamLink.current(app, camera.id, camera.host()))
        val main = shadowOf(android.os.Looper.getMainLooper())
        val source = WallSource(SavedCamera(camera.id, camera.name, camera.host(), false), 0)
        val returns = mutableListOf<StreamLink?>()
        fun monitor(link: StreamLink) = StreamReturn(app, source, link) { returns.add(it) }
        val stopped = monitor(current)
        check(stopped.start())
        stopped.close()
        main.idleFor(java.time.Duration.ofSeconds(31))
        assertEquals(0, returns.size)
        val changed = monitor(current.copy(network = ShadowNetwork.newInstance(8)))
        check(changed.start())
        main.idleFor(java.time.Duration.ofSeconds(2))
        assertEquals(1, returns.size)
        assertNull(returns.single())
        val old = monitor(current)
        check(old.start())
        main.idleFor(java.time.Duration.ofSeconds(27))
        assertEquals(1, returns.size)
        main.idleFor(java.time.Duration.ofSeconds(5))
        assertEquals(2, returns.size)
        assertEquals(current, returns.last())
        main.idleFor(java.time.Duration.ofSeconds(300))
        assertEquals(2, returns.size)
    }

    @Test
    fun refusalDisablesAdaptiveAndForcedLighterStreamsTogether() {
        val app = RuntimeEnvironment.getApplication()
        val id = camera.id
        val prefs = app.getSharedPreferences("viewer17", Context.MODE_PRIVATE)
        assertFalse(adaptiveTiles(app, id))
        prefs.edit().putBoolean("$id.adaptive", true).putBoolean("$id.light", true)
            .putBoolean("$id.vpnLight", true).apply()
        check(adaptiveTiles(app, id))
        disableLightTiles(app, id)
        assertFalse(adaptiveTiles(app, id))
        assertFalse(lightTiles(app, id))
        assertFalse(vpnLightTiles(app, id))
    }

    @Test
    fun failedSingleStreamChecksNetworkAndReentersPlaybackAdmissionBeforeSaving() {
        val intent =
            Intent(RuntimeEnvironment.getApplication(), CameraPreviewActivity::class.java)
                .putExtra(CameraPreviewActivity.EXTRA_ID, camera.id)
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java, intent)
        val host = controller.get()
        ReflectionHelpers.getField<MutableList<CameraProfile>>(host, "cameras").add(camera)
        // The X3-WQ-B screen uses one stacked frame. Motor routing needs a rendered image in this mode.
        FrameRegionPicker.save(RuntimeEnvironment.getApplication(), camera.id, FrameRegion.STACK)
        controller.create()
        val gate = checkNotNull(PlaybackAdmission.shared.tryAcquire(PlaybackKind.CARD))
        try {
            val network = wifi(host)
            val ui = ReflectionHelpers.getField<LivePreviewUi>(host, "ui")
            val stream = ReflectionHelpers.getField<LiveCameraStream>(host, "primary")
            val route = ReflectionHelpers.getField<PreviewRoute>(host, "route")
            assertEquals(network, route.watch(camera, network))
            ReflectionHelpers.setField(host, "started", true)
            val fail = LiveCameraStream::class.java.getDeclaredMethod("fail", Integer.TYPE)
            fail.isAccessible = true
            fail.invoke(stream, R.string.live_rtsp_404)
            assertNull(route.network)
            assertEquals(View.VISIBLE, ui.repair.visibility)
            assertEquals(View.GONE, ui.rememberStream.visibility)
            assertEquals(FrameRegion.STACK, ui.first.region)
            assertFalse(ui.control.isEnabled)
            val trial = checkNotNull(StreamRepair.candidate(camera, "/2", "", ""))
            host.tryStream(stream, trial, ShadowNetwork.newInstance(99))
            assertNull(stream.quality)
            host.tryStream(stream, trial, network)
            assertSame(trial, stream.quality)
            assertEquals(host.getString(R.string.playback_resources_busy), ui.status.text.toString())
            assertEquals(View.GONE, ui.rememberStream.visibility)
            stream.clearFailure()
            ReflectionHelpers.setField(stream, "rendered", true)
            host.streaming(stream)
            assertEquals(View.VISIBLE, ui.rememberStream.visibility)
            assertEquals(View.GONE, ui.repair.visibility)
            assertEquals("/1", StreamRepair.path(host.camera))
        } finally {
            FrameRegionPicker.forget(host, camera.id)
            gate.close()
            controller.destroy()
        }
    }
}
