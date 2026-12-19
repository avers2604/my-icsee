package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class PtzDispatchTest {
    @Test
    fun partialWriteStillSendsOnePairedStopAndCannotReplay() {
        val events = mutableListOf<String>()
        val link =
            object : XmPtzMove.Link {
                override fun send(
                    sequence: Int,
                    direction: Direction?,
                ) {
                    events += "start $sequence $direction"
                    throw IOException("Uncertain write")
                }

                override fun stop(
                    sequence: Int,
                    previous: Direction,
                ) {
                    events += "stop $sequence $previous"
                }

                override fun acknowledge(sequence: Int) = error("No reply expected")
            }
        val move = XmPtzMove(Direction.RIGHT)
        assertThrows(IOException::class.java) { move.execute(link, 7) }
        move.cancel()
        assertThrows(IOException::class.java) { move.execute(link, 7) }
        assertEquals(listOf("start 7 RIGHT", "stop 8 RIGHT"), events)
    }

    @Test
    fun cancellationBeforeDispatchDoesNotConsumeASequenceOrSuppressAnExplicitStop() {
        val events = mutableListOf<String>()
        val link =
            object : XmPtzMove.Link {
                override fun send(
                    sequence: Int,
                    direction: Direction?,
                ) {
                    events += "send $sequence $direction"
                }

                override fun acknowledge(sequence: Int) {
                    events += "ack $sequence"
                }
            }
        val queued = XmPtzMove(Direction.LEFT)
        queued.cancel()
        assertEquals(9, queued.execute(link, 9))
        assertFalse(queued.sent())
        val explicitStop = XmPtzMove(null)
        explicitStop.cancel()
        assertEquals(10, explicitStop.execute(link, 9))
        assertEquals(listOf("send 9 null", "ack 9"), events)
    }

    @Test
    fun onvifStopFailureIsReturnedOnceWithoutAnotherSend() {
        val count = AtomicInteger()
        val failure = IOException("No acknowledgement")
        val pulse =
            PtzPulse({
                count.incrementAndGet()
                throw failure
            })
        pulse.sent()
        pulse.cancelWait()
        assertSame(failure, assertThrows(IOException::class.java) { pulse.await() })
        assertThrows(IllegalStateException::class.java) { pulse.sent() }
        assertEquals(1, count.get())
    }
}
