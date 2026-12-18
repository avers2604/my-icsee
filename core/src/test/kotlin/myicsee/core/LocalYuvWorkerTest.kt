package myicsee.core

import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

fun main() {
    val now = AtomicLong(100)
    val calls = AtomicInteger()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val retiredEntered = CountDownLatch(1)
    val retiredRelease = CountDownLatch(1)
    val results = LinkedBlockingQueue<LocalObservationEnvelope>()
    val y = ByteArray(4) { 235.toByte() }
    val uv = ByteArray(1) { 128.toByte() }
    val transform = checkNotNull(InferenceFrameTransform.create(2, 2, 0, 2, 2))
    val worker =
        LocalYuvWorker(DetectorSpec(2, 2, 1, mapOf(1 to "person")), now::get, { rgb ->
            when (calls.incrementAndGet()) {
                1 -> {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                3 -> {
                    retiredEntered.countDown()
                    check(retiredRelease.await(5, TimeUnit.SECONDS))
                }
            }
            check(rgb.all { it == 255.toByte() })
            mapOf(
                "detection_boxes" to OnnxFloatTensor(longArrayOf(1, 1, 4), FloatArray(4)),
                "detection_classes" to OnnxFloatTensor(longArrayOf(1, 1), FloatArray(1)),
                "detection_scores" to OnnxFloatTensor(longArrayOf(1, 1), FloatArray(1)),
                "num_detections" to OnnxFloatTensor(longArrayOf(1), FloatArray(1)),
            )
        }, { results.add(it) })

    fun submit(
        epoch: Long,
        valid: Boolean = true,
    ): Boolean =
        worker.submit(
            epoch,
            now.get(),
            YuvInput(
                transform,
                Yuv420Plane(ByteBuffer.wrap(if (valid) y else ByteArray(1)), 2, 1),
                Yuv420Plane(ByteBuffer.wrap(uv), 1, 1),
                Yuv420Plane(ByteBuffer.wrap(uv), 1, 1),
                YuvColor.BT601_LIMITED,
            ),
        )

    fun result() = checkNotNull(results.poll(5, TimeUnit.SECONDS))
    try {
        check(!submit(1))
        worker.start(1)
        check(submit(1))
        check(entered.await(5, TimeUnit.SECONDS))
        y.fill(0) // decoder buffer may be overwritten immediately after submit returns
        now.set(350)
        check(!submit(1))
        release.countDown()
        check(result() == LocalObservationEnvelope(1, 100, PersonObservation(PersonState.ABSENT)))
        y.fill(235.toByte())
        check(submit(1))
        check(result().result.state == PersonState.ABSENT)
        now.set(600)
        check(submit(1))
        check(retiredEntered.await(5, TimeUnit.SECONDS))
        worker.stop()
        worker.start(2)
        now.set(900)
        check(!submit(2))
        retiredRelease.countDown()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!submit(2)) {
            check(System.nanoTime() < deadline)
            Thread.yield()
        }
        check(result() == LocalObservationEnvelope(2, 900, PersonObservation(PersonState.ABSENT)))
        now.set(1200)
        check(!submit(2, false))
        check(result().result.state == PersonState.UNAVAILABLE)
        worker.close()
        check(worker.awaitTermination(5000))
        check(!submit(2))
        check(runCatching { worker.start(3) }.isFailure)
        check(calls.get() == 4 && results.isEmpty())
    } finally {
        release.countDown()
        retiredRelease.countDown()
        worker.close()
        check(worker.awaitTermination(5000))
    }
    val closeEntered = CountDownLatch(1)
    val closeRelease = CountDownLatch(1)
    val closing =
        LocalYuvWorker(DetectorSpec(2, 2, 1, mapOf(1 to "person")), now::get, {
            closeEntered.countDown()
            check(closeRelease.await(5, TimeUnit.SECONDS))
            null
        }, { results.add(it) })
    try {
        closing.start(1)
        check(
            closing.submit(
                1,
                now.get(),
                YuvInput(
                    transform,
                    Yuv420Plane(ByteBuffer.wrap(y), 2, 1),
                    Yuv420Plane(ByteBuffer.wrap(uv), 1, 1),
                    Yuv420Plane(ByteBuffer.wrap(uv), 1, 1),
                    YuvColor.BT601_LIMITED,
                ),
            ),
        )
        check(closeEntered.await(5, TimeUnit.SECONDS))
        closing.close()
        check(!closing.awaitTermination(10)) // native model still holds its resources
        closeRelease.countDown()
        check(closing.awaitTermination(5000))
        check(results.isEmpty())
    } finally {
        closeRelease.countDown()
        closing.close()
        check(closing.awaitTermination(5000))
    }
    println("Local YUV worker fixtures passed")
}
