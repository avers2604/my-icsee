package myicsee.app.camera

import myicsee.core.LocalObservationDelivery
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class VisionPipelineTest {
    @Test
    fun packedInputsMatchTheOriginalFullCanvasByteForByteAcrossFrames() {
        for ((w, h) in listOf(320 to 180, 179 to 320, 320 to 320, 1 to 1, 319 to 319)) {
            val rgb = VisionRgb(VisionInput(w, h))
            val tensor = rgb.tensor
            assertTrue(tensor.isDirect)
            assertEquals(w * h, rgb.pixels.size)
            repeat(2) { pass ->
                val old = IntArray(320 * 320) { 0x7f7f7f }
                for (i in rgb.pixels.indices) {
                    val pixel = (i + pass) * 0x2a5b789
                    rgb.pixels[i] = pixel
                    old[((320 - h) / 2 + i / w) * 320 + (320 - w) / 2 + i % w] = pixel
                }
                rgb.pack()
                assertSame(tensor, rgb.tensor)
                assertEquals(0, tensor.position())
                val actual = ByteArray(tensor.remaining())
                tensor.get(actual)
                val expected = ByteArray(old.size * 3) { (old[it / 3] ushr (16 - 8 * (it % 3))).toByte() }
                assertArrayEquals(expected, actual)
            }
            rgb.close()
            assertTrue(rgb.pixels.all { it == 0 })
            assertEquals(320 * 320 * 3, tensor.remaining())
            assertTrue(ByteArray(tensor.remaining()).also { tensor.get(it) }.all { it == 0.toByte() })
        }
    }

    @Test
    fun compressedFallbackRejectsTruncationAndTrailingData() {
        for (size in listOf(32, 4_563_520)) {
            assertTrue(runCatching { VisionWeights.stream(ByteArrayInputStream(ByteArray(size))) }.isFailure)
        }
    }

    @Test
    fun redrawExpiresAtTheFirstStaleMillisecondEvenWhenInferenceIsSlow() {
        for (age in listOf(0L, 123L, 500L)) {
            val policy = LocalObservationDelivery().apply { start(1) }
            val now = 1000L + age
            val box = NormalizedBox(.1f, .2f, .6f, .7f)
            policy.accept(1, 1000, now, PersonObservation(PersonState.PRESENT, box))
            val deadline = now + visionExpiryDelay(1000, now)
            assertEquals(box, policy.current(deadline - 1).box)
            assertNull(policy.current(deadline).box)
        }
    }
}
