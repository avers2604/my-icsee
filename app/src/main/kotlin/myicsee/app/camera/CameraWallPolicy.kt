package myicsee.app.camera

import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind

/** The picker holds display metadata only. An extra lens is an alternative, not a third stream. */
internal data class WallSource(
    val camera: SavedCamera,
    val lens: Int,
) {
    fun distinctFrom(other: WallSource): Boolean = camera.id != other.camera.id && camera.host != other.camera.host
}

internal fun wallChoices(saved: List<SavedCamera>): List<WallSource> =
    buildList {
        saved.filter { !it.name.isNullOrBlank() && !it.host.isNullOrBlank() }.distinctBy { it.id }.forEach {
            add(WallSource(it, 0))
            if (it.dualLens) add(WallSource(it, 1))
        }
    }

internal fun wallPair(choices: List<WallSource>): List<WallSource> {
    val first = choices.firstOrNull() ?: return emptyList()
    val second = choices.firstOrNull { it.distinctFrom(first) } ?: return emptyList()
    return listOf(first, second)
}

/** Main-thread owner. Keep the global lease until the last player has actually been released. */
internal class WallAdmission(
    private val gate: PlaybackAdmission = PlaybackAdmission.shared,
) {
    private val sessions = mutableSetOf<Ticket>()
    private var lease: PlaybackAdmission.Lease? = null

    inner class Ticket internal constructor(
        val source: WallSource,
    ) : AutoCloseable {
        /** Handover happens only after the other tile has stopped. No admission gap. */
        fun takeLease(): PlaybackAdmission.Lease? {
            if (sessions.singleOrNull() !== this) return null
            val held = lease ?: return null
            sessions.remove(this)
            lease = null
            return held
        }

        override fun close() {
            if (sessions.remove(this) && sessions.isEmpty()) {
                lease?.close()
                lease = null
            }
        }
    }

    fun enter(source: WallSource): Ticket? {
        if (sessions.size >= 2 || sessions.any { !source.distinctFrom(it.source) }) return null
        if (lease == null) lease = gate.tryAcquire(PlaybackKind.FULLSCREEN) ?: return null
        return Ticket(source).also { sessions.add(it) }
    }
}

/** Resolve both selections against current saved profiles. An intent cannot add an endpoint. */
internal fun selectedWallPair(
    choices: List<WallSource>,
    ids: Array<String>?,
    lenses: IntArray?,
): List<WallSource> {
    if (ids?.size != 2 || lenses?.size != 2) return wallPair(choices)
    val pair = ids.indices.map { index ->
        choices.singleOrNull { it.camera.id == ids[index] && it.lens == lenses[index] }
            ?: return wallPair(choices)
    }
    return if (pair.first().distinctFrom(pair.last())) pair else wallPair(choices)
}
