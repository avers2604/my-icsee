package myicsee.app.camera

import android.app.Activity
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import androidx.core.view.allViews
import myicsee.app.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
class IntegratedCameraAndroidTest {
    @Test fun noNativeLoginIsNeededToRevokePermissionOrIdentifyChangedNetwork() {
        val app = RuntimeEnvironment.getApplication()
        val camera = CameraProfile.newId()
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 8)
        val network = ShadowNetwork.newInstance(901)
        val other = ShadowNetwork.newInstance(902)
        val recent = SdkRecent(34567, 1)
        val profiles = app.getSharedPreferences("camera_profiles_v1", 0)
        val controls = app.getSharedPreferences("camera_controls_v1", 0)
        val viewer = app.getSharedPreferences("viewer17", 0)
        val vault = CameraVault(app)
        // Synthetic revisions only. No Keystore, camera network or vendor native binary.
        profiles.edit().putString(camera, "aaaaaaaaaaaaaaaa.dummy").commit()
        val revision = vault.controlRevision(camera)
        try {
            assertFalse(SdkAccess.allowed(app, camera, recent, network))
            SdkAccess.verified(app, camera, recent, revision, network)
            assertTrue(SdkAccess.allowed(app, camera, recent, network))
            assertFalse(SdkAccess.allowed(app, camera, recent, other))
            assertFalse(SdkAccess.allowed(app, camera, recent, null))
            controls.edit().putString(camera, "bbbbbbbbbbbbbbbb.dummy").commit()
            assertFalse(SdkAccess.allowed(app, camera, recent, network))
            val profile = checkNotNull(CameraProfile.of(camera, "Test", "rtsp://192.168.9.9/main", "", ""))
            assertNull(vault.verifiedControlLogin(profile))
            assertTrue(CameraVault.forgetControls(app, camera))
            assertFalse(SdkAccess.allowed(app, camera, recent, network))
        } finally {
            profiles.edit().remove(camera).commit()
            controls.edit().remove(camera).commit()
            viewer.edit().remove("$camera.localAccess26").commit()
        }
    }

    @Test fun archiveControlsFollowTheCursorAndDoNotOpenAFilmByThemselves() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val host = controller.get()
        val start = LocalDateTime.of(2026, 12, 31, 23, 0)
        val range = SdkMediaRange(start.plusSeconds(18), start.plusSeconds(42))
        val selected = mutableListOf<SdkMediaRange>()
        val timeline = SdkArchiveTimeline(host, 0, SdkArchiveHour(start, listOf(range))) { clip, _ ->
            selected.add(clip)
        }
        try {
            host.setContentView(timeline.panel)
            val bar = timeline.panel.allViews.filterIsInstance<SeekBar>().single()
            val preview = timeline.panel.allViews.filterIsInstance<Button>()
                .single { it.text.toString() == host.getString(R.string.sdk26a_preview) }
            assertFalse(preview.isEnabled)
            bar.progress = 19
            assertTrue(preview.isEnabled)
            assertTrue(selected.isEmpty())
            preview.performClick()
            assertEquals(listOf(SdkMediaRange(start.plusSeconds(19), start.plusSeconds(29))), selected)
            bar.progress = 42
            assertFalse(preview.isEnabled)
            timeline.allow(false)
            assertFalse(bar.isEnabled)
        } finally {
            timeline.close()
            controller.pause().stop().destroy()
        }
    }
}
