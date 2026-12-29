package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class StreamRepairTest {
    private val saved =
        checkNotNull(CameraProfile.of(CameraProfile.newId(), "Door", "rtsp://192.168.9.4:8554/1", "test", "fixture"))

    @Test
    fun manualPathOnlyPreservesCameraIdentity() {
        val trial = checkNotNull(StreamRepair.candidate(saved, "/2", saved.user, saved.password))
        assertEquals(saved.id, trial.id)
        assertEquals(saved.name, trial.name)
        assertEquals("rtsp://192.168.9.4:8554/2", trial.endpoint)
        assertEquals("/1", StreamRepair.path(saved))
        assertEquals(saved.password, trial.password)
        assertEquals(trial.endpoint, RecoveredProfile.merge(saved, trial, 0)?.endpoint)
    }

    @Test
    fun editorRejectsRedirectsEmbeddedCredentialsAndInvalidLogins() {
        for (path in listOf("", "rtsp://192.168.9.9/1", "//other", "/../x", "/%2F", "/1?user=a", "/1#t", "/x@foo")) {
            assertNull(path, StreamRepair.candidate(saved, path, "", ""))
        }
        assertNull(StreamRepair.candidate(saved, "/1", "", "fixture"))
        assertNull(StreamRepair.candidate(saved, "/1", "invalid:login", ""))
        assertEquals("", StreamRepair.candidate(saved, "/1", "", "")?.user)
    }

    @Test
    fun onvifCredentialsOnlyChangeAtTheApprovedEndpoint() {
        val service = "http://192.168.9.4:8899/onvif/device_service"
        val owner = checkNotNull(saved.withOnvif(service, "main"))
        val trial = checkNotNull(StreamRepair.candidate(owner, "/2", "other", "p@ss"))
        assertEquals(owner.endpoint, trial.endpoint)
        assertEquals(owner.deviceService, trial.deviceService)
        assertEquals("main", trial.profileToken)
        assertEquals("other", trial.user)
        assertEquals("p@ss", trial.password)
    }

    private fun profile(
        token: String,
        source: String = "lens1",
        codec: String = "H264",
    ) = Profile(token, token, codec, 640, 480, "", source)

    @Test
    fun sameSourceH264FirstAndRefreshAvailableEvenOnSingleProfile() {
        val main = profile("main", codec = "H265")
        val small = profile("small")
        val profiles =
            listOf(
                main,
                profile("other", "lens2"),
                profile("dup"),
                profile("dup"),
                profile("jpeg", codec = "JPEG"),
                small,
            )
        assertEquals(listOf(small, main), availableProfiles(profiles, "main", "lens1"))
        assertEquals(listOf(main), availableProfiles(listOf(main), "main", "lens1"))
    }

    @Test
    fun unknownSourceOnlyAllowsRefreshingOriginalToken() {
        val main = profile("main", "")
        assertEquals(listOf(main), availableProfiles(listOf(main, profile("small", "")), "main", ""))
    }

    @Test
    fun rejectMissingAmbiguousOrReassignedProfile() {
        val main = profile("main")
        assertThrows(IOException::class.java) { availableProfiles(listOf(main), "gone", "") }
        assertThrows(IOException::class.java) { availableProfiles(listOf(main, main), "main", "") }
        assertThrows(IOException::class.java) { availableProfiles(listOf(main), "main", "lens2") }
    }
}
