package myicsee.core

import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

fun main() {
    val now = AtomicLong(100)
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val observations = LinkedBlockingQueue<LocalObservationEnvelope>()
    val session =
        LocalAnalysisSession(DetectorSpec(2, 2, 1, mapOf(1 to "person")), now::get, {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            mapOf(
                "detection_boxes" to OnnxFloatTensor(longArrayOf(1, 1, 4), FloatArray(4)),
                "detection_classes" to OnnxFloatTensor(longArrayOf(1, 1), FloatArray(1)),
                "detection_scores" to OnnxFloatTensor(longArrayOf(1, 1), FloatArray(1)),
                "num_detections" to OnnxFloatTensor(longArrayOf(1), FloatArray(1)),
            )
        }, { observations.add(it) })
    val transform = checkNotNull(InferenceFrameTransform.create(2, 2, 0, 2, 2))
    val y = Yuv420Plane(ByteBuffer.wrap(ByteArray(4) { 16 }), 2, 1)
    val uv = Yuv420Plane(ByteBuffer.wrap(ByteArray(1) { 128.toByte() }), 1, 1)

    fun submit(
        epoch: Long,
        pts: Long,
    ) = session.output(epoch, pts) { worker, receipt ->
        worker.submit(epoch, receipt, YuvInput(transform, y, uv, uv, YuvColor.BT601_LIMITED))
    }
    try {
        check(!session.input(1, 0, 100))
        session.start(1)
        check(session.input(1, 0, 100))
        check(submit(1, 0))
        check(entered.await(5, TimeUnit.SECONDS))
        check(!submit(1, 0))
        session.stop()
        session.start(2)
        now.set(400)
        check(!session.input(1, 1, 400))
        check(session.input(2, 0, 400))
        check(!submit(1, 0))
        check(!submit(2, 0)) // retired model still owns its slot
        check(!submit(2, 0)) // consumed even when busy
        release.countDown()
        now.set(700)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var pts = 1L
        while (true) {
            check(session.input(2, pts, 700))
            if (submit(2, pts)) break
            check(System.nanoTime() < deadline)
            pts++
            Thread.yield()
        }
        check(
            observations.poll(5, TimeUnit.SECONDS) ==
                LocalObservationEnvelope(2, 700, PersonObservation(PersonState.ABSENT)),
        )
        now.set(1000)
        check(session.input(2, ++pts, 1000))
        check(
            !session.output(2, pts) { worker, receipt ->
                worker.rejectFrame(2, receipt)
                false
            },
        )
        check(observations.poll(5, TimeUnit.SECONDS)?.result?.state == PersonState.UNAVAILABLE)
        session.close()
        check(session.awaitTermination(5000))
        check(!session.input(2, ++pts, 1000))
        check(runCatching { session.start(3) }.isFailure)
        check(observations.isEmpty())
    } finally {
        release.countDown()
        session.close()
        check(session.awaitTermination(5000))
    }
    println("Local analysis session fixtures passed")
}
