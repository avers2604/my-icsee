package myicsee.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.util.Base64

/**
 * Golden plaintext records produced by the pre-migration Java writeUTF field sequence.
 * The supplementary character in the name distinguishes modified UTF-8 from standard UTF-8.
 * These are synthetic data. No camera, network or device keystore is used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class CameraVaultAndroidTest {
    private val id = "474c4740-1089-448a-a9f1-7f4268d926ba"
    private val vault = CameraVault(RuntimeEnvironment.getApplication())
    private val encoder =
        CameraVault::class.java.getDeclaredMethod("encode", CameraProfile::class.java).apply { isAccessible = true }
    private val decoder =
        CameraVault::class.java
            .getDeclaredMethod("decode", DataInputStream::class.java, String::class.java)
            .apply { isAccessible = true }

    private val fourFields =
        Base64.getDecoder().decode(
            "AA/QotC10YHRgiDtoLztvqUAHHJ0c3A6Ly8xOTIuMTY4LjguMjI6NTU0L21haW4ABnZpZXdlcgARdGVzdC3Qv9Cw0YDQvtC70Yw=",
        )
    private val sixFields =
        Base64.getDecoder().decode(
            "AA/QotC10YHRgiDtoLztvqUAHHJ0c3A6Ly8xOTIuMTY4LjguMjI6NTU0L21haW4ABnZpZXdlcgARdGVzdC3Qv9Cw0YDQvtC70YwA" +
                "LWh0dHA6Ly8xOTIuMTY4LjguMjI6ODg5OS9vbnZpZi9kZXZpY2Vfc2VydmljZQAIcHJvZmlsZTE=",
        )
    private val tenFields =
        Base64.getDecoder().decode(
            "AA/QotC10YHRgiDtoLztvqUAHHJ0c3A6Ly8xOTIuMTY4LjguMjI6NTU0L21haW4ABnZpZXdlcgARdGVzdC3Qv9Cw0YDQvtC70YwA" +
                "LWh0dHA6Ly8xOTIuMTY4LjguMjI6ODg5OS9vbnZpZi9kZXZpY2Vfc2VydmljZQAIcHJvZmlsZTEABWZpcnN0AAZzZWNvbmQA" +
                "G3J0c3A6Ly8xOTIuMTY4LjguMjI6NTU0L3N1YgAIcHJvZmlsZTI=",
        )

    private fun decode(record: ByteArray): CameraProfile? =
        DataInputStream(record.inputStream()).use { input -> decoder.invoke(vault, input, id) as CameraProfile? }

    private fun verify(
        record: ByteArray,
        expected: ByteArray = record,
    ): CameraProfile {
        val camera = checkNotNull(decode(record))
        assertEquals(id, camera.id)
        assertEquals("Тест 🎥", camera.name)
        assertEquals("rtsp://192.168.8.22:554/main", camera.endpoint)
        assertEquals("viewer", camera.user)
        assertEquals("test-пароль", camera.password)
        assertArrayEquals(expected, encoder.invoke(vault, camera) as ByteArray)
        return camera
    }

    @Test
    fun legacyRtspAddsExactlyTwoEmptyFieldsWhenSaved() {
        val canonical = fourFields + byteArrayOf(0, 0, 0, 0)
        assertFalse(verify(fourFields, canonical).hasOnvif())
        assertFalse(verify(canonical).hasSecondLens())
    }

    @Test
    fun onvifProfileRetainsServiceAndToken() {
        val camera = verify(sixFields)
        assertEquals("http://192.168.8.22:8899/onvif/device_service", camera.deviceService)
        assertEquals("profile1", camera.profileToken)
        assertFalse(camera.hasSecondLens())
    }

    @Test
    fun bothLensSourcesAndProfilesArePreserved() {
        val camera = verify(tenFields)
        assertTrue(camera.hasSecondLens())
        assertEquals("first", camera.firstSource)
        assertEquals("second", camera.secondSource)
        assertEquals("rtsp://192.168.8.22:554/sub", camera.secondEndpoint)
        assertEquals("profile2", camera.secondToken)
    }

    @Test
    fun trailingDataIsNotAcceptedAsAnExtraProfile() {
        assertNull(decode(tenFields + byteArrayOf(0)))
        assertNull(decode(fourFields + byteArrayOf(0, 0, 0, 0, 0)))
    }
}
