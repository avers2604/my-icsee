package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class StreamEditorAndroidTest {
    private val saved = checkNotNull(ManualConnection.profile("rtsp://192.168.9.4:8554/1", "Test", "guest", "fixture"))

    private fun texts(view: View): List<TextView> =
        when (view) {
            is TextView -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
            else -> emptyList()
        }

    @Test
    fun editorChangesOnlyThePathOnExplicitPlayAndKeepsSecretsOutOfViewState() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        val host = controller.get()
        var candidate: CameraProfile? = null
        val editor = StreamEditor(host, saved) { candidate = it }
        try {
            editor.show()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val controls = texts(checkNotNull(dialog.window).decorView)
            assertFalse(controls.any { it.text.contains(saved.password) })
            val fields = controls.filterIsInstance<EditText>()
            assertEquals(3, fields.size)
            assertTrue(fields.none { it.isSaveEnabled })
            val path = fields.single { it.hint == host.getString(R.string.repair_path) }
            assertEquals("/1", path.text.toString())
            path.setText("//elsewhere")
            val play = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            play.performClick()
            assertNull(candidate)
            assertTrue(dialog.isShowing)
            controls.filterIsInstance<Button>().single { it.text == "/2" }.performClick()
            assertEquals("/2", path.text.toString())
            assertNull(candidate)
            play.performClick()
            val trial = checkNotNull(candidate)
            assertEquals("rtsp://192.168.9.4:8554/2", trial.endpoint)
            assertTrue(trial.password == saved.password)
            assertEquals("/1", StreamRepair.path(saved))
        } finally {
            editor.close()
            controller.destroy()
        }
    }

    @Test
    fun cancelledLoginChangesAreClearedWithoutSubmitting() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        val editor = StreamEditor(controller.get(), saved) { error("Unexpected submission") }
        try {
            editor.show()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val controls = texts(checkNotNull(dialog.window).decorView)
            val change = controls.filterIsInstance<CheckBox>().single()
            assertFalse(change.isChecked)
            change.performClick()
            val password = controls.filterIsInstance<EditText>().last()
            assertTrue(password.text.isEmpty())
            password.setText("uncommitted")
            editor.close()
            assertTrue(password.text.isEmpty())
        } finally {
            editor.close()
            controller.destroy()
        }
    }
}
