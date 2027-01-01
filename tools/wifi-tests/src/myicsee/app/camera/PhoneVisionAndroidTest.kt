package myicsee.app.camera

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowNetwork
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/** Resource and consent checks only. Android native inference is deliberately not emulated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class PhoneVisionAndroidTest {
    @Test
    fun modelAssetMatchesTheBundledMetadataVariant() {
        val assets = RuntimeEnvironment.getApplication().assets
        val bytes = assets.open("vision/efficientdet-lite0.tflite").use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b", digest)
        assertTrue(assets.open("vision/NOTICE.txt").bufferedReader().use { digest in it.readText() })
    }

    @Test
    fun mappedOrStreamedWeightsExposeTheSameCompleteModel() {
        val context = RuntimeEnvironment.getApplication()
        val loaded = VisionWeights.open(context)
        assertTrue(loaded.isDirect)
        assertEquals(ByteOrder.nativeOrder(), loaded.order())
        assertEquals(0, loaded.position())
        assertEquals(4_563_519, loaded.remaining())
        val streamed = context.assets.open("vision/efficientdet-lite0.tflite").use { VisionWeights.stream(it) }
        assertEquals(streamed, loaded)
    }

    private fun choices(view: View): List<CheckBox> =
        when (view) {
            is CheckBox -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { choices(view.getChildAt(it)) }
            else -> emptyList()
        }

    @Test
    fun eventChoicesRequireSeparateClipConsentAndResetWhenDisabled() {
        val host = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val form = android.widget.LinearLayout(host.get())
            val prefs = VisionEventChoices(host.get(), EncodedReplay())
            prefs.addTo(form)
            val boxes = choices(form)
            val journal = boxes.single { it.text == host.get().getString(R.string.vision28_journal) }
            val clip = boxes.single { it.text == host.get().getString(R.string.vision28_clips) }
            val unattended = boxes.single { it.text == host.get().getString(R.string.conditions29_bag) }
            assertTrue(prefs.options() == null)
            journal.isChecked = true
            assertEquals(VisionEventOptions(), prefs.options())
            clip.isChecked = true
            unattended.isChecked = true
            assertTrue(checkNotNull(prefs.options()).clips)
            assertTrue(checkNotNull(prefs.options()).unattended)
            journal.isChecked = false
            assertFalse(clip.isChecked)
            assertFalse(unattended.isChecked)
            assertTrue(prefs.options() == null)
        } finally {
            host.destroy()
        }
    }

    @Test
    fun eachConsentIsOffAndStackedStreamNeverOffersTheMotor() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        val host = controller.get()
        val frame = CameraVideoFrame(host)
        val camera =
            checkNotNull(
                CameraProfile
                    .of(CameraProfile.newId(), "Test", "rtsp://192.168.9.4/1", "", "")
                    ?.withOnvif("http://192.168.9.4/onvif/device_service", "main"),
            )
        val vision = PhoneVision(host)
        try {
            for (region in listOf(FrameRegion.FULL, FrameRegion.STACK)) {
                frame.selectRegion(region)
                vision.show(camera, 0, frame, AtomicLong(1000), ShadowNetwork.newInstance(1))
                val dialog = ShadowAlertDialog.getLatestAlertDialog()
                val boxes = choices(checkNotNull(dialog.window).decorView)
                assertFalse(boxes.any { it.isChecked })
                val offersPan = boxes.any { it.text == host.getString(R.string.vision_follow) }
                assertEquals(region == FrameRegion.FULL, offersPan)
                val notifications = boxes.singleOrNull { it.text == host.getString(R.string.vision22_notify) }
                if (notifications != null) {
                    val photo = boxes.single { it.text == host.getString(R.string.vision22_crop) }
                    assertEquals(View.GONE, photo.visibility)
                    notifications.isChecked = true
                    assertEquals(View.VISIBLE, photo.visibility)
                    assertFalse(photo.isChecked)
                    photo.isChecked = true
                    notifications.isChecked = false
                    assertFalse(photo.isChecked)
                    assertEquals(View.GONE, photo.visibility)
                }
                val economy = boxes.single { it.text == host.getString(R.string.vision22_eco) }
                assertTrue(economy.isEnabled)
                economy.isChecked = true
                if (offersPan) {
                    val follow = boxes.single { it.text == host.getString(R.string.vision_follow) }
                    val choose = boxes.single { it.text == host.getString(R.string.vision29_choose) }
                    val home = boxes.single { it.text == host.getString(R.string.vision29_home) }
                    assertEquals(View.GONE, choose.visibility)
                    assertEquals(View.GONE, home.visibility)
                    follow.isChecked = true
                    assertEquals(View.VISIBLE, choose.visibility)
                    assertEquals(View.VISIBLE, home.visibility)
                    choose.isChecked = true
                    home.isChecked = true
                    assertFalse(economy.isChecked)
                    assertFalse(economy.isEnabled)
                    follow.isChecked = false
                    assertFalse(choose.isChecked)
                    assertFalse(home.isChecked)
                    assertEquals(View.GONE, choose.visibility)
                    assertEquals(View.GONE, home.visibility)
                    assertTrue(economy.isEnabled)
                }
                vision.close()
                assertFalse(dialog.isShowing)
            }
        } finally {
            vision.close()
            controller.destroy()
        }
    }
}
