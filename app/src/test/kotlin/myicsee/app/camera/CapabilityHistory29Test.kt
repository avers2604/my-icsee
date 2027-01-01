package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test

class CapabilityHistory29Test {
    private val first = ObservedResponse(true, 34567, 0, ObservedFeature.VIDEO, 1_000L)

    @Test fun confirmationSurvivesReloadOnlyForMatchingProfileAndControlRevision() {
        val encoded = CapabilityLog.encode("profile-A", listOf(first))
        assertEquals(listOf(first), CapabilityLog.read("profile-A", encoded, 1_100L))
        assertEquals(listOf(first), CapabilityLog.read("profile-A", encoded, 1_900_000_000_000L))
        assertTrue(CapabilityLog.read("profile-B", encoded, 1_100L).isEmpty())
        assertTrue(CapabilityLog.read("profile-A", null, 1_100L).isEmpty())
        assertTrue(CapabilityLog.read("profile-A", encoded, 999L).isEmpty())
    }

    @Test fun perChannelProtocolPortAndDeviceHistoryRemainDistinct() {
        val newer = first.copy(at = 1_200L)
        val others = listOf(
            first.copy(sdk = false), first.copy(port = 34568), first.copy(channel = null),
            first.copy(channel = 1), first.copy(feature = ObservedFeature.LIGHT),
        )
        val merged = CapabilityLog.merge(listOf(first) + others, listOf(newer), 2_000L)
        assertEquals(listOf(newer) + others, merged)
        assertEquals(merged, CapabilityLog.read("r", CapabilityLog.encode("r", merged), 2_000L))
        assertEquals(merged, CapabilityLog.merge(merged, listOf(first), 2_000L))
    }

    @Test fun aCorruptOrUnknownResponseCannotCreateAConfirmation() {
        val bad = listOf("SDK/0/0/VIDEO/1", "XM/34567/64/LIGHT/1", "SDK/34567/-2/VIDEO/1",
            "SDK/34567/0/PASSWORD/1", "SDK/34567/0/VIDEO/0", "fake/34567/0/VIDEO/1",
            "SDK/34567/0/VIDEO/1/trailing")
        assertTrue(CapabilityLog.read("r", "r\n" + bad.joinToString("\n"), 2_000L).isEmpty())
        assertTrue(CapabilityLog.read("r", "r\n" + "x".repeat(9000), 2_000L).isEmpty())
    }

    @Test fun latestSixtyFourAreBoundedAcrossChannels() {
        val many = (0..63).map { first.copy(channel = it, at = it + 1L) }
        val merged = CapabilityLog.merge(many, listOf(first.copy(feature = ObservedFeature.PTZ)), 2_000L)
        assertEquals(64, merged.size)
        assertEquals(ObservedFeature.PTZ, merged.first().feature)
        assertFalse(many.first() in merged)
        assertEquals(merged, CapabilityLog.read("r", CapabilityLog.encode("r", merged), 2_000L))
    }
}
