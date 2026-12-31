package myicsee.app.camera

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class SdkPlaybackTest {
    private val start = LocalDateTime.of(2026, 12, 31, 23, 59, 40)
    private val picker = SdkPlayback(SdkMediaRange(start, start.plusSeconds(20)))

    @Test fun seekUsesCameraDateAndLastSecondBeforeMidnight() {
        assertEquals(19, picker.lastSecond)
        assertEquals(86399 to 100086399, picker.arguments(19) { time ->
            assertTrue(time.contentEquals(intArrayOf(2026, 12, 31, 0, 0, 0)))
            100000000
        })
        assertEquals(start.plusSeconds(1), picker.target(1))
    }

    @Test fun seekDoesNotCrossFileBoundaryOrWrapAnInvalidNativeTime() {
        for (invalid in listOf(-1, 20, Int.MAX_VALUE)) {
            assertNull(picker.arguments(invalid) { error("SDK must not be called") })
        }
        for (bad in listOf(-1, 0, Int.MAX_VALUE)) assertNull(picker.arguments(0) { bad })
        val midnight = start.plusSeconds(20)
        val single = SdkPlayback(SdkMediaRange(midnight, midnight.plusSeconds(1)))
        assertEquals(0, single.lastSecond)
        assertEquals(0 to 86400, single.arguments(0) { 86400 })
        assertNull(single.target(1))
    }

    @Test fun playCommandsRequireRunningArchiveWithoutFileOrVoiceWork() {
        for (mask in 0..15) {
            assertEquals(mask == 9, SdkPlayback.canMove(mask and 1 != 0, mask and 2 != 0,
                mask and 4 != 0, mask and 8 != 0))
        }
        assertEquals(listOf(-2, -1, 0, 1, 2), SdkPlayback.speeds.toList())
    }

    @Test fun channelChangesRequireARealNewTargetAndNoPendingOperation() {
        for (a in listOf(0, 1, 63)) {
            assertFalse(SdkRecent.canSwitch(a, a, false, false, true))
            val b = if (a == 0) 63 else 0
            assertTrue(SdkRecent.canSwitch(a, b, false, false, true))
            assertFalse(SdkRecent.canSwitch(a, b, true, false, true))
            assertFalse(SdkRecent.canSwitch(a, b, false, true, true))
            assertFalse(SdkRecent.canSwitch(a, b, false, false, false))
            assertFalse(SdkRecent.canSwitch(a, 64, false, false, true))
            assertFalse(SdkRecent.canSwitch(a, -1, false, false, true))
        }
    }

    @Test fun preferencesRoundTripWithoutStoringLoginOrAddresses() {
        for (port in listOf(1, 34567, 65535)) for (channel in 0..63) {
            val value = SdkRecent(port, channel)
            assertEquals(value, SdkRecent.decode(value.encode()))
        }
        for (bad in listOf(0, -1, 255, (65536 shl 8), (9000 shl 8) or 64)) {
            assertEquals(SdkRecent(), SdkRecent.decode(bad))
        }
        assertFailsWith<IllegalArgumentException> { SdkRecent(65536, 0) }
        assertFailsWith<IllegalArgumentException> { SdkRecent(1, -1) }
    }
}
