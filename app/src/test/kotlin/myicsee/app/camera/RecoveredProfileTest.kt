package myicsee.app.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecoveredProfileTest {
    private val id = CameraProfile.newId()
    private val host = "10.1.1.9"
    private val service = "http://$host:8899/onvif/device_service"

    private fun rtsp(
        path: String = "/main",
        key: String = id,
        user: String = "operator",
        password: String = "example",
        base: String = "rtsp://$host",
    ) = checkNotNull(CameraProfile.of(key, "Entry", base + path, user, password))

    private fun onvif(
        path: String = "/main",
        token: String = "main",
    ) = checkNotNull(rtsp(path).withOnvif(service, token))

    private val pair = checkNotNull(onvif().withSecondLens("one", "two", "rtsp://$host/second", "second"))

    private fun refused(
        owner: CameraProfile,
        candidate: CameraProfile,
        lens: Int = 0,
    ) {
        assertNull(RecoveredProfile.merge(owner, candidate, lens))
        assertFalse(RecoveredProfile.changed(owner, candidate, lens))
    }

    @Test
    fun manualEditKeepsIdentityAndDoesNotInventOnvif() {
        val current = rtsp()
        val attempt = checkNotNull(rtsp("/sub", user = "viewer", password = "new").renamed("Ignore"))
        val result = assertNotNull(RecoveredProfile.merge(current, attempt, 0))
        assertEquals(current.id, result.id)
        assertEquals(current.name, result.name)
        assertEquals(attempt.endpoint, result.endpoint)
        assertEquals(attempt.user, result.user)
        assertEquals(attempt.password, result.password)
        assertFalse(result.hasOnvif())
        assertFalse(result.hasSecondLens())
        assertTrue(RecoveredProfile.changed(current, rtsp(password = "new"), 0))
        assertTrue(RecoveredProfile.changed(current, rtsp(user = "viewer"), 0))
        assertFalse(RecoveredProfile.changed(current, checkNotNull(current.renamed("Alias")), 0))
    }

    @Test
    fun rejectsMismatchedCameraAndMalformedManualEntries() {
        val current = rtsp()
        refused(current, rtsp(key = CameraProfile.newId()))
        refused(current, rtsp(base = "rtsp://10.1.1.10"))
        refused(current, rtsp(user = ""))
        refused(current, rtsp(user = "operator:invalid"))
        refused(current, rtsp("/../invalid"))
        refused(current, rtsp("/main?password=ignored"))
        refused(current, onvif())
        refused(current, rtsp(), 1)
        refused(pair, onvif(), -1)
        refused(pair, onvif(), 2)
    }

    @Test
    fun onvifCanRefreshUriOrTokenWithinTheSameService() {
        val current = onvif()
        val fresh = onvif("/main?profile=stream")
        val merged = assertNotNull(RecoveredProfile.merge(current, fresh, 0))
        assertEquals(fresh.endpoint, merged.endpoint)
        assertEquals(service, merged.deviceService)
        assertEquals(current.profileToken, merged.profileToken)
        assertTrue(RecoveredProfile.changed(current, fresh, 0))
        assertTrue(RecoveredProfile.changed(current, onvif(token = "updated"), 0))
        assertFalse(RecoveredProfile.changed(current, current, 0))
        refused(current, rtsp())
        refused(current, checkNotNull(rtsp().withOnvif("http://$host/onvif", "main")))
        refused(current, pair)
    }

    @Test
    fun singleOnvifLoginCorrectionKeepsExactStreamAndIdentity() {
        val current = onvif()
        val edited = checkNotNull(rtsp(user = "viewer", password = "new").withOnvif(service, "main"))
        val result = assertNotNull(RecoveredProfile.merge(current, checkNotNull(edited.renamed("Ignore")), 0))
        assertEquals(current.id, result.id)
        assertEquals(current.name, result.name)
        assertEquals(current.endpoint, result.endpoint)
        assertEquals(current.deviceService, result.deviceService)
        assertEquals(current.profileToken, result.profileToken)
        assertEquals(edited.user, result.user)
        assertEquals(edited.password, result.password)
        assertTrue(RecoveredProfile.changed(current, edited, 0))
        assertTrue(
            RecoveredProfile.changed(current, checkNotNull(rtsp(password = "new").withOnvif(service, "main")), 0),
        )
        assertTrue(RecoveredProfile.changed(current, checkNotNull(rtsp(user = "viewer").withOnvif(service, "main")), 0))
    }

    @Test
    fun rejectsLoginCorrectionForChangedOnvifStreamOrPair() {
        val current = onvif()
        val edited = rtsp(password = "new")
        refused(current, checkNotNull(edited.withOnvif(service, "other")))
        refused(current, checkNotNull(edited.withOnvif("http://$host/onvif", "main")))
        refused(current, checkNotNull(rtsp("/sub", user = "viewer").withOnvif(service, "main")))
        refused(current, checkNotNull(rtsp("/main?x", password = "new").withOnvif(service, "main")))
        refused(current, checkNotNull(rtsp(base = "rtsp://$host:8554", password = "new").withOnvif(service, "main")))
        refused(current, checkNotNull(rtsp(key = CameraProfile.newId(), password = "new").withOnvif(service, "main")))
        refused(pair, checkNotNull(edited.withOnvif(service, "main")))
        refused(pair, checkNotNull(rtsp("/second", user = "viewer").withOnvif(service, "second")), 1)
    }

    @Test
    fun replacesEitherLensWithoutMutatingTheOtherOrSourceTokens() {
        val candidate = onvif("/sub", "sub")
        val first = assertNotNull(RecoveredProfile.merge(pair, candidate, 0))
        assertEquals(candidate.endpoint, first.endpoint)
        assertEquals(candidate.profileToken, first.profileToken)
        assertEquals(pair.secondEndpoint, first.secondEndpoint)
        assertEquals(pair.secondToken, first.secondToken)
        val second = assertNotNull(RecoveredProfile.merge(pair, candidate, 1))
        assertEquals(pair.endpoint, second.endpoint)
        assertEquals(pair.profileToken, second.profileToken)
        assertEquals(candidate.endpoint, second.secondEndpoint)
        assertEquals(candidate.profileToken, second.secondToken)
        for (result in listOf(first, second)) {
            assertEquals(pair.id, result.id)
            assertEquals(pair.name, result.name)
            assertEquals(pair.firstSource, result.firstSource)
            assertEquals(pair.secondSource, result.secondSource)
            assertEquals(service, result.deviceService)
            assertEquals(pair.user, result.user)
            assertEquals(pair.password, result.password)
        }
        assertFalse(RecoveredProfile.changed(pair, pair, 0))
        assertFalse(RecoveredProfile.changed(pair, checkNotNull(pair.secondLens()), 1))
        assertTrue(RecoveredProfile.changed(pair, onvif("/second", "new"), 1))
        assertTrue(RecoveredProfile.changed(pair, onvif("/new", "second"), 1))
    }

    @Test
    fun rejectsDuplicateAddressOrTokenEvenForImplicitDefaultPort() {
        refused(pair, onvif("/second", "sub"))
        refused(pair, onvif("/sub", "second"))
        refused(pair, onvif("/main", "sub"), 1)
        refused(pair, onvif("/sub", "main"), 1)
        val duplicate = checkNotNull(rtsp("/main", base = "rtsp://$host:554").withOnvif(service, "sub"))
        refused(pair, duplicate, 1)
        val differentSources = checkNotNull(onvif().withSecondLens("other", "two", "rtsp://$host/second", "second"))
        refused(pair, differentSources)
        refused(pair, pair, 1)
    }
}
