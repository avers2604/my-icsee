package myicsee.app.camera

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import myicsee.app.CloudSettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class CloudAndroidTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val camera =
        checkNotNull(CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://192.168.10.1/test", "", ""))

    @Test
    fun unknownProfileCannotCreateAnOrphanAndDeletionRemovesDamagedBindings() {
        val vault = CameraVault(context)
        val links = context.getSharedPreferences("camera_p2p_v1", Context.MODE_PRIVATE)
        val link = checkNotNull(CloudLink.create("0123456789abcdef", 1, true))
        assertFalse(vault.cloud.update(camera.id, camera.host(), link))
        assertFalse(links.contains(camera.id))
        links.edit().putString(camera.id, "invalid").commit()
        assertNull(vault.cloud.find(camera))
        assertTrue(vault.delete(camera.id))
        assertFalse(links.contains(camera.id))
    }

    @Test
    fun noLocalOrRemoteUrisAreOpenedAsSelectedImages() {
        val resolver = context.contentResolver
        assertNull(CloudQr.read(resolver, Uri.parse("https://example.test/qr.png")))
        assertNull(CloudQr.read(resolver, Uri.parse("file:///test.png")))
    }

    @Test
    fun noLaunchForUnsavedCameraAndNoAppLevelScreenshotBlock() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        assertFalse(CloudRouter.maybeStart(activity, camera))
        assertNull(shadowOf(activity).nextStartedActivity)
        controller.pause().stop().destroy()
        val viewer = Robolectric.buildActivity(CloudSettingsActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            0,
            viewer
                .get()
                .window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE,
        )
        assertEquals(
            0,
            viewer
                .get()
                .window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        viewer.pause().stop().destroy()
    }

    @Test
    fun newActivitiesAreInternalOnly() {
        val activities =
            context.packageManager
                .getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_ACTIVITIES,
                ).activities
                .orEmpty()
        assertFalse(activities.single { it.name == CloudSettingsActivity::class.java.name }.exported)
        assertFalse(activities.any { it.name.endsWith(".CameraWallActivity") || it.name.endsWith(".CloudViewerActivity") })
        val sdk = activities.singleOrNull { it.name.endsWith(".SdkCameraActivity") }
        assertEquals(SdkEntry.enabled, sdk != null)
        if (sdk != null) assertFalse(sdk.exported)
    }
}
