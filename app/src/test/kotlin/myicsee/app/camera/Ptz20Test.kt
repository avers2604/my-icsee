package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.core.DetectionZones
import myicsee.core.NormalizedBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Ptz20Test {
    @Test
    fun manualCalibrationNeverChangesThePermittedAxis() {
        for (flipPan in listOf(false, true)) {
            for (flipTilt in listOf(false, true)) {
                val axes = PtzAxes(flipPan, flipTilt)
                for (direction in Direction.entries) {
                    val adjusted = axes.apply(direction)
                    assertEquals(direction, axes.apply(adjusted))
                    for (allowed in XmPtzMotor.Axes.entries) {
                        val motor = XmPtzMotor(3, allowed, XmPtzMotor.Source.ABILITY)
                        assertEquals(motor.allows(direction), motor.allows(adjusted))
                    }
                }
            }
        }
        assertEquals(Direction.RIGHT, PtzAxes(true, false).apply(Direction.LEFT))
        assertEquals(Direction.UP, PtzAxes(true, false).apply(Direction.UP))
        assertEquals(Direction.DOWN, PtzAxes(false, true).apply(Direction.UP))
    }

    @Test
    fun separateMotorSettingsAfterRoutingChanges() {
        val motor = XmPtzMotor(1, XmPtzMotor.Axes.BOTH_AXES, XmPtzMotor.Source.ABILITY)
        val key = PtzCalibration.xmKey(motor)
        assertEquals(key, PtzCalibration.xmKey(motor.copy()))
        assertNotEquals(key, PtzCalibration.xmKey(motor.copy(channel = 0)))
        assertNotEquals(key, PtzCalibration.xmKey(motor.copy(source = XmPtzMotor.Source.CHANNELS)))
        assertNotEquals(key, PtzCalibration.xmKey(motor.copy(axes = XmPtzMotor.Axes.HORIZONTAL_ONLY)))
        assertNotEquals(PtzCalibration.tag("ab", "c"), PtzCalibration.tag("a", "bc"))
    }

    @Test
    fun noDualLensClaimsFromQualityOrCropping() {
        val both = PtzLensState(true, true, true, true, false)
        assertEquals(PtzLensState.Mode.BOTH, both.mode)
        assertEquals(PtzLensState.Mode.MISSING, both.copy(secondFrame = false).mode)
        assertEquals(PtzLensState.Mode.MISSING, both.copy(firstFrame = false).mode)
        assertEquals(PtzLensState.Mode.SEPARATE, both.copy(together = false).mode)
        assertEquals(PtzLensState.Mode.CROP, both.copy(paired = false, cropped = true).mode)
        assertEquals(PtzLensState.Mode.SINGLE, both.copy(paired = false).mode)
    }

    @Test
    fun presetLinkRequiresOriginalLensGeometryMotorAndLivePreset() {
        val box = NormalizedBox(.1f, .3f, .4f, .8f)
        val other = NormalizedBox(.12f, .3f, .4f, .8f)
        val zones = DetectionZones(listOf(box), listOf(other))
        val link = PtzZoneLink.available("A", 0, zones).single()
        val p = Preset("first", "Door")
        val fresh = Preset("first", "Door")
        val mark = link.mark(p)
        assertSame(fresh, link.resolve(mark, listOf(fresh)))
        assertNull(link.resolve(mark, emptyList()))
        assertNull(link.resolve(mark, listOf(p, fresh)))
        assertNull(link.resolve(mark, listOf(Preset("first", "Garden"))))
        assertNull(link.resolve(mark, listOf(Preset("second", "Door"))))
        assertNull(PtzZoneLink("A", 1, 0, box).resolve(mark, listOf(fresh)))
        assertNull(PtzZoneLink("A", 0, 0, other).resolve(mark, listOf(fresh)))
        assertNull(PtzZoneLink("B", 0, 0, box).resolve(mark, listOf(fresh)))
        assertTrue(PtzZoneLink.available("A", 0, DetectionZones(exclusions = listOf(box))).isEmpty())
    }

    @Test
    fun cancelBeforeWriteSuppressesCommandAndDoesNotSendStop() {
        val guard = PtzManualMove { error("Not sent") }
        guard.cancel()
        assertThrows(IOException::class.java, guard::checkDispatch)
        assertFalse(guard.finish())
    }

    @Test
    fun cancelDuringWriteSendsOnlyOneStopAfterDispatch() {
        val count = AtomicInteger()
        val guard = PtzManualMove { count.incrementAndGet() }
        guard.checkDispatch()
        guard.cancel()
        assertEquals(0, count.get())
        guard.sent()
        guard.cancel()
        assertTrue(guard.finish())
        assertEquals(1, count.get())
        assertThrows(IOException::class.java, guard::checkDispatch)
    }

    @Test
    fun cancelDoesNotWaitForMoveReplyAndFailureDoesNotRetry() {
        val count = AtomicInteger()
        val sent = CountDownLatch(1)
        val guard = PtzManualMove {
            count.incrementAndGet()
            sent.countDown()
            throw IOException("offline")
        }
        guard.checkDispatch()
        guard.sent()
        guard.cancel()
        assertTrue(sent.await(2, TimeUnit.SECONDS))
        assertThrows(IOException::class.java) { guard.finish() }
        guard.cancel()
        assertEquals(1, count.get())
    }

    @Test
    fun normalAcknowledgmentDoesNotTriggerFurtherMotion() {
        val guard = PtzManualMove { error("No stop expected") }
        guard.checkDispatch()
        guard.sent()
        assertFalse(guard.finish())
        guard.cancel()
        assertFalse(guard.finish())
    }
}
