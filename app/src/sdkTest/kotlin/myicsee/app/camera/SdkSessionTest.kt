package myicsee.app.camera

import com.lib.EPTZCMD
import org.junit.Assert.*
import org.junit.Test

class SdkSessionTest {
    @Test fun noHostNamesExternalAddressesOrEmbeddedCredentials() {
        for (host in listOf("127.0.0.1", "8.8.8.8", "name.invalid", "10.1.1.2:555", "user@192.168.9.9", "10.0.00.2")) {
            assertNull(SdkEntry.device(host, "34567"))
        }
        assertEquals("192.168.8.5:34567", SdkEntry.device("192.168.8.5", "34567"))
        for (port in listOf("0", "65536", "123456", " 80", "00001", "-1")) {
            assertNull(SdkEntry.device("10.0.0.9", port))
        }
    }

    @Test fun channelsAreOneBasedOnlyInTheUi() {
        for (c in 1..64) assertEquals(c - 1, SdkEntry.channel(c.toString()))
        for (c in listOf("0", "65", "0001", "", "+1", "01", " 2", "1.1", "1/2")) assertNull(SdkEntry.channel(c))
    }

    @Test fun sdkNeverBorrowsAnotherConnectionOrUsesAnImplicitTunnel() {
        for (mask in 0..31) {
            fun flag(n: Int) = mask and (1 shl n) != 0
            assertEquals(mask == 1, SdkEntry.usable(flag(0), flag(1), flag(2), flag(3), flag(4)))
        }
    }

    @Test fun oneLoginPerStatusAndLateDuplicateResultsAreIgnored() {
        val gate = SdkGate()
        assertFalse(gate.sendLogin())
        assertFalse(gate.login(true))
        assertTrue(gate.checkDevice())
        assertFalse(gate.checkDevice())
        assertTrue(gate.sendLogin())
        assertFalse(gate.sendLogin())
        assertTrue(gate.login(true))
        assertFalse(gate.login(true))
        assertFalse(gate.sendLogin())
        assertTrue(gate.open)
        gate.end()
        assertFalse(gate.open)
        assertFalse(gate.login(true))
        assertFalse(gate.checkDevice())
    }

    @Test fun aRefusalOrPauseCannotBeFollowedByAutoLogin() {
        for (stop in 0..2) {
            val gate = SdkGate()
            gate.checkDevice()
            if (stop > 0) gate.sendLogin()
            if (stop == 2) gate.login(false) else gate.end()
            assertTrue(gate.closed)
            assertFalse(gate.login(true))
            assertFalse(gate.sendLogin())
            assertFalse(gate.checkDevice())
        }
    }

    @Test fun everyMovementStopsOnItsOwnChannelWithTheOriginalSpeed() {
        for (channel in listOf(0, 1, 63)) {
            val motion = SdkMotion("10.0.0.9:34567", channel)
            for (cmd in EPTZCMD.TILT_UP..EPTZCMD.IRIS_CLOSE) {
                val move = checkNotNull(motion.start(cmd, 3))
                assertFalse(move.isStop)
                assertNull(motion.start(EPTZCMD.ZOOM_IN, 2))
                val stop = checkNotNull(motion.stop())
                assertEquals(move.devId, stop.devId)
                assertEquals(channel, stop.chnId)
                assertEquals(cmd, stop.ptzCommandId)
                assertEquals(3, stop.speed)
                assertTrue(stop.isStop)
                assertFalse(motion.current(move.seq))
                assertTrue(motion.current(stop.seq))
                assertNull(motion.stop())
            }
        }
    }

    @Test fun rejectsInvalidMotorIndicesAndNonMotionCommands() {
        val motion = SdkMotion("test", 0)
        for (cmd in listOf(-1, EPTZCMD.EXTPTZ_OPERATION_ALARM, EPTZCMD.EXTPTZ_OPERATION_RESET)) {
            assertNull(motion.start(cmd, 2))
        }
        assertNull(motion.start(EPTZCMD.PAN_LEFT, 9))
        assertNull(SdkMotion("test", 64).start(EPTZCMD.TILT_DOWN, 3))
        assertNull(SdkMotion("test", -1).start(EPTZCMD.TILT_DOWN, 3))
    }
}
