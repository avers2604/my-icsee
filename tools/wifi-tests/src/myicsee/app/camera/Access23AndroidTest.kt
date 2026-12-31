package myicsee.app.camera

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Access23AndroidTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun makeCamera(guest: Boolean = false) = checkNotNull(
        CameraProfile.of(CameraProfile.newId(), "Entry", "rtsp://192.168.10.13/live",
            if (guest) "" else "viewer23", if (guest) "" else "example23"),
    )

    @Test
    fun videoShortcutOnlyFillsThisFormAndNeverResetsTheSavedMode() {
        val camera = makeCamera()
        val fields = ControlFields(context, camera, "operator23", "separate23")
        fields.onReset { error("Unexpected reset") }
        val shortcut = fields.getChildAt(2)
        assertEquals(View.VISIBLE, shortcut.visibility)
        val toggle = fields.getChildAt(0) as Button
        toggle.performClick()
        val details = fields.getChildAt(1) as LinearLayout
        (details.getChildAt(2) as CheckBox).isChecked = true
        toggle.performClick()
        assertTrue(shortcut.performClick())
        assertFalse(fields.remember())
        assertEquals(camera.user, fields.user())
        assertEquals(camera.password, fields.password())
        assertEquals(context.getString(R.string.access23_video_edit), toggle.text.toString())
        assertEquals(View.GONE, shortcut.visibility)
    }

    @Test
    fun videoShortcutCannotInheritPermissionToReplaceAnOperatorLogin() {
        val camera = makeCamera()
        val fields = ControlFields(context, camera, "operator23", "separate23")
        var accepted = true
        fields.useSeparateConsent { accepted = false }
        assertTrue(accepted)
        assertTrue(fields.getChildAt(2).performClick())
        assertFalse(accepted)
        assertFalse(fields.remember())
    }

    @Test
    fun guestAndIdenticalVideoLoginsHaveNoShortcut() {
        for (camera in listOf(makeCamera(), makeCamera(true))) {
            val fields = ControlFields(context, camera, camera)
            assertEquals(View.GONE, fields.getChildAt(2).visibility)
            assertTrue(fields.ready())
            assertFalse(fields.remember())
        }
    }

    @Test
    fun overviewUsesOnlyFixedLabelsAndShowsClassicForDiagnostics() {
        val camera = makeCamera()
        val record = ControlAccess.record(camera, "operator23", "separate23", true)
        val access = ControlAccess.restore(camera, record)
        val summary = access.description(context, camera)
        assertEquals(context.getString(R.string.access23_summary, context.getString(R.string.access23_compat),
            context.getString(R.string.access23_separate)), summary)
        assertTrue(access.description(context, camera, classicOnly = true).contains(context.getString(R.string.access23_classic)))
        val other = makeCamera()
        val fallback = ControlAccess.restore(other, record)
        assertTrue(fallback.description(context, other).contains(context.getString(R.string.access23_video)))
        val guest = makeCamera(true)
        assertTrue(ControlAccess.restore(guest, null).description(context, guest).contains(context.getString(R.string.access23_guest)))
    }
}
