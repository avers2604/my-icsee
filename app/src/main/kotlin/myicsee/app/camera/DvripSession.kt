package myicsee.app.camera

import myicsee.app.camera.DvripLightingClient.Change
import myicsee.app.camera.DvripLightingWire.Section
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** One decision in a foreground dialog. Never touch the socket from the UI thread. */
internal class DvripDecision<T : Any>(
    private val now: () -> Long = System::nanoTime,
) : AutoCloseable {
    private val until = now() + TimeUnit.SECONDS.toNanos(SECONDS.toLong())
    private val latch = CountDownLatch(1)
    private val answer = AtomicReference<T?>()

    @Volatile private var closed = false

    class Expired : IOException("Confirmation expired")

    fun send(value: T): Boolean {
        if (closed || until - now() <= 0 || !answer.compareAndSet(null, value)) return false
        latch.countDown()
        return true
    }

    private fun remaining(): Long {
        val left = until - now()
        if (left <= 0 || closed) throw Expired()
        return left
    }

    fun await(checkNetwork: () -> Unit): T {
        try {
            while (true) {
                val signalled = latch.await(minOf(remaining(), POLL_NS), TimeUnit.NANOSECONDS)
                checkNetwork()
                remaining()
                if (signalled) return answer.get() ?: throw Expired()
            }
        } finally {
            close()
        }
    }

    override fun close() {
        closed = true
        latch.countDown()
    }

    companion object {
        const val SECONDS = 15
        private const val POLL_NS = 500_000_000L
    }
}

/** One read, one optional choice, fresh inputs, one write, one verification on the same connection. */
internal object DvripLightSession {
    enum class Action { QUICK, MODE }

    enum class Step {
        MODE,
        MODE_AFTER_QUICK,
        QUICK,
        ;

        val count get() = 1 + if (this == MODE) DvripQuickLight.INSPECT_INFO else DvripQuickLight.INSPECT_SUPPORT
        val write get() = count + 2 + if (this == QUICK) 1 else 0
        val fresh get() = write - 1
        val verify get() = write + 1
    }

    interface Port {
        val sid: Int

        fun readConfig(
            seq: Int,
            section: Section,
        ): Any?

        fun inputs(seq: Int): Int?

        fun functions(seq: Int): Any?

        fun applyLight(
            packet: ByteArray,
            seq: Int,
            matches: (Any?) -> Boolean,
        ): Change
    }

    class Result(
        val status: DvripLightingStatus,
        val action: Action? = null,
        val outcome: Change? = null,
        val ambiguous: Boolean = false,
    )

    fun run(
        port: Port,
        choose: (DvripLightingStatus) -> Action,
    ): Result {
        val params = DvripLightingStatus.channel(port.readConfig(1, Section.PARAMETERS))
        val ex = DvripLightingStatus.channel(port.readConfig(2, Section.EXTENDED))
        val quickField = DvripQuickLight.value(ex) != null
        val mode = DvripWhiteLight.mode(ex)
        if (!quickField && mode == null) return Result(DvripLightingStatus.from(params, ex))
        val count = port.inputs(DvripQuickLight.INSPECT_INFO)
        val quick =
            count == 1 &&
                quickField &&
                DvripQuickLight.supported(count, port.functions(DvripQuickLight.INSPECT_SUPPORT))
        val status = DvripLightingStatus.from(params, ex, quick)
        return when {
            count != 1 -> Result(status, ambiguous = true)
            !quick && mode == null -> Result(status)
            else -> confirm(port, status, quickField, choose)
        }
    }

    private fun confirm(
        port: Port,
        status: DvripLightingStatus,
        quickField: Boolean,
        choose: (DvripLightingStatus) -> Action,
    ): Result {
        val action = choose(status)
        val result =
            when (action) {
                Action.QUICK -> changeQuick(port, status.quickWhite)
                Action.MODE -> changeMode(port, status.white, quickField)
            }
        return Result(status, action, result)
    }

    private fun changeQuick(
        port: Port,
        expected: Boolean?,
    ): Change {
        val step = Step.QUICK
        if (expected == null || port.inputs(step.count) != 1) return Change.NOT_SENT
        val system = port.functions(step.count + 1)
        val fresh = if (DvripQuickLight.supported(1, system)) port.readConfig(step.fresh, Section.EXTENDED) else null
        return if (DvripQuickLight.value(fresh) == expected) {
            val packet = DvripLightingWire.encodeQuickWhiteWrite(port.sid, fresh, expected, 1, system, step)
            port.applyLight(packet, step.write) { DvripQuickLight.value(it) == !expected }
        } else {
            Change.NOT_SENT
        }
    }

    private fun changeMode(
        port: Port,
        expected: String?,
        afterQuick: Boolean,
    ): Change {
        val target = DvripWhiteLight.opposite(expected) ?: return Change.NOT_SENT
        val step = if (afterQuick) Step.MODE_AFTER_QUICK else Step.MODE
        val fresh = if (port.inputs(step.count) == 1) port.readConfig(step.fresh, Section.EXTENDED) else null
        if (expected == null || DvripWhiteLight.mode(fresh) != expected) return Change.NOT_SENT
        val packet = DvripLightingWire.encodeWhiteWrite(port.sid, fresh, expected, target, step)
        return port.applyLight(packet, step.write) { DvripWhiteLight.mode(it) == target }
    }
}
