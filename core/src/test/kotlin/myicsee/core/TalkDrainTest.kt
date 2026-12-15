package myicsee.core

import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    val entered = CountDownLatch(1)
    val closed = CountDownLatch(1)
    val failures = AtomicInteger()
    val blocking = object : Socket() {
        override fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int {
                entered.countDown()
                check(closed.await(5, TimeUnit.SECONDS))
                return -1
            }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int = read()
        }
        override fun close() { closed.countDown() }
    }
    val drain = TalkDrain(blocking, Runnable { failures.incrementAndGet() })
    drain.start()
    check(entered.await(5, TimeUnit.SECONDS))
    drain.close()
    drain.close()
    check(closed.count == 0L && failures.get() == 0)
    check(runCatching { drain.start() }.isFailure)

    val failed = CountDownLatch(1)
    val reads = AtomicInteger()
    val eof = object : Socket() {
        override fun getInputStream(): InputStream = object : InputStream() {
            override fun read(): Int {
                if (reads.incrementAndGet() == 1) throw SocketTimeoutException()
                return -1
            }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int = read()
        }
        override fun close() = Unit
    }
    TalkDrain(eof, Runnable { failed.countDown() }).use {
        it.start()
        check(failed.await(5, TimeUnit.SECONDS) && reads.get() == 2)
    }
    val neverStarted = TalkDrain(eof, Runnable { error("Not started") })
    neverStarted.close()
    check(runCatching { neverStarted.start() }.isFailure)
    println("TalkDrain: cancellation, timeout, EOF, repeated close and unused scope passed")
}
