package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import myicsee.app.R
import myicsee.core.DvripAttemptGuard.State
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
class ControlRecoveryAndroidTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun profile(last: Int) = checkNotNull(
        CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://192.168.9.$last/live", "viewer", "example"),
    )
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun all(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) repeat(view.childCount) { addAll(all(view.getChildAt(it))) }
    }

    @Test
    fun countdownAndEditingNeverReserveHostOrReplayALightRequest() {
        val camera = profile(143)
        val host = camera.host()
        val local = ControlAttemptGuard()
        assertTrue(local.begin(app, host))
        local.finish(app, host, 205)
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            DvripLightingDialog(controller.get(), camera).use { light ->
                light.show()
                val error = DvripControlDialog::class.java.getDeclaredMethod("denied", Int::class.javaPrimitiveType)
                error.isAccessible = true
                error.invoke(light, R.string.dvrip_locked)
                val notice = dialog()
                DvripFeedback.failure(notice, host)
                val message = notice.findViewById<TextView>(android.R.id.message)
                assertTrue(message.text.contains("205"))
                assertFalse(message.text.contains(camera.password))
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
                assertTrue(message.text.contains("298"))
                val edit = notice.getButton(AlertDialog.BUTTON_POSITIVE)
                assertEquals(app.getString(R.string.control30_edit), edit.text.toString())
                edit.performClick()
                val form = dialog()
                assertNotSame(notice, form)
                val read = form.getButton(AlertDialog.BUTTON_POSITIVE)
                assertFalse(read.isEnabled)
                val fields = all(form.window!!.decorView).filterIsInstance<ControlFields>().single()
                val items = all(fields)
                val password = items.filterIsInstance<EditText>().last()
                assertTrue(password.isShown)
                assertFalse(fields.ready())
                val consent = items.filterIsInstance<CheckBox>().single { it.text == app.getString(R.string.control30_check) }
                consent.performClick()
                assertTrue(fields.ready())
                password.setText("changed")
                assertFalse(consent.isChecked)
                assertFalse(fields.ready())
                assertEquals(State.DENIED, DvripLightingClient.loginStatus(app, host).state)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(299))
                assertTrue(read.isEnabled)
                assertTrue(form.isShowing)
                assertEquals(State.READY, DvripLightingClient.loginStatus(app, host).state)
                assertTrue(DvripLightingClient.needsReview(app, host))
                assertThrows(ControlReviewRequired::class.java) { CameraVault.controlLogin(app, camera) }
                assertEquals("example", camera.password)
                light.close()
                assertEquals("", fields.password())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun guestRequiresConsentAndChangingFieldsRevokesIt() {
        val camera = profile(144)
        val fields = ControlFields(app, camera, "", "")
        fields.protectControl(unreadable = false, confirmGuest = true, forLight = true)
        val consent = all(fields).filterIsInstance<CheckBox>().single { it.text == app.getString(R.string.control30_guest) }
        assertFalse(fields.ready())
        consent.performClick()
        assertTrue(fields.ready())
        val name = all(fields).filterIsInstance<EditText>().first()
        name.setText("operator")
        assertFalse(consent.isChecked)
        assertTrue(fields.ready())
        name.setText("")
        assertFalse(fields.ready())
    }

    @Test
    fun brokenSavedRecordCannotSupplyVideoLoginToControlOrQuickActions() {
        val camera = profile(145)
        val store = app.getSharedPreferences("camera_controls_v1", 0)
        assertSame(camera, CameraVault.controlLogin(app, camera))
        store.edit().putString(camera.id, "invalid").commit()
        val form = CameraVault.controlAccess(app, camera)
        assertTrue(form.unreadable)
        assertEquals("", form.profile.user)
        assertEquals("", form.profile.password)
        assertNull(CameraVault(app).verifiedControlLogin(camera))
        assertThrows(ControlReviewRequired::class.java) { CameraVault.controlLogin(app, camera) }
        assertTrue(ControlAccess.stored(camera, true, profile(146)).unreadable)
        assertEquals("example", camera.password)
    }

    @Test
    fun sdkDenialIsNotDisplayedAsANegativeCameraCode() {
        val camera = profile(147)
        assertTrue(DvripLightingClient.beginSdk(app, camera.host()))
        DvripLightingClient.finishSdk(app, camera.host(), accepted = false, denied = true)
        val hint = checkNotNull(DvripFeedback.status(app, camera.host()))
        assertTrue(hint.contains("SDK"))
        assertFalse(hint.contains("-1"))
        assertFalse(DvripLightingClient.beginSdk(app, camera.host()))
        assertFalse(DvripLightingClient.needsReview(app, profile(148).host()))
    }
}
