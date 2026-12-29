package myicsee.app.camera

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myicsee.app.R

private const val HOME_LIMIT = 2
private const val DEFAULT_ASPECT = 16.0 / 9

/** A partially hidden card yields to a more visible card. Never allocate both lanes to one camera. */
internal data class HomeVisibility(val id: String, val pixels: Int, val height: Int)

internal fun homeSources(
    records: List<SavedCamera>,
    visible: List<HomeVisibility>,
    lenses: Map<String, Int>,
    editing: String? = null,
): List<WallSource> {
    val byId = records.associateBy { it.id }
    val ordered = visible.filter { it.height > 0 && it.pixels > 0 }.sortedByDescending {
        it.pixels.toDouble() / it.height
    }
    return buildList {
        for (row in ordered) {
            val camera = byId[row.id] ?: continue
            if (camera.id == editing || camera.name.isNullOrBlank() || camera.host.isNullOrBlank()) continue
            val lens = if (camera.dualLens && lenses[camera.id] == 1) 1 else 0
            val source = WallSource(camera, lens)
            if (all { source.distinctFrom(it) }) add(source)
            if (size == HOME_LIMIT) break
        }
    }
}

/** Share available height in proportion to each stream's real aspect, preserving the whole frame. */
internal fun homeHeights(
    width: Float,
    room: Float,
    aspects: List<Double?>,
): List<Float> {
    val natural = aspects.map {
        width / (it?.takeIf { a -> a.isFinite() && a > 0 } ?: DEFAULT_ASPECT).toFloat()
    }
    val scale = (room / natural.sum().coerceAtLeast(1f)).coerceIn(0f, 1f)
    return natural.map { (it * scale).coerceAtLeast(112f) }
}

/** Retain only sanitized refusals across scrolls, configuration changes and foreground transitions. */
internal class HomeRefusals {
    companion object {
        // Both activities run on the main thread. A refused wall login must block Home autoplay.
        // Keep only host and sanitized error in memory. Do not retain an Activity or profile.
        val session = HomeRefusals()
    }

    private val byHost = mutableMapOf<String, Int>()

    fun note(source: WallSource, error: Int) {
        val host = source.camera.host ?: return
        if (LiveFailure.accessIssue(error) || error == R.string.camera_preview_credentials ||
            error == R.string.stream_light_denied
        ) {
            byHost[host] = error
        }
    }

    fun reason(source: WallSource) = byHost[source.camera.host]

    fun retry(source: WallSource) {
        byHost.remove(source.camera.host)
    }

    fun retain(saved: List<SavedCamera>) {
        byHost.keys.retainAll(saved.mapNotNull { it.host }.toSet())
    }
}

/** One owner in MainActivity. Surface and player lifetimes do not depend on lazy item prefetch. */
internal class HomeBoard(
    private val activity: ComponentActivity,
    private val refusals: HomeRefusals,
    private val group: WallAdmission = WallAdmission(),
    private val read: suspend (String) -> CameraProfile? = { id ->
        withContext(Dispatchers.IO) { CameraVault(activity).read(id) }
    },
) {
    private val tiles = mutableStateMapOf<String, CameraWallTile>()

    // A tall card must not shrink as soon as its decoder goes out of view during a scroll.
    private val dimensions = mutableMapOf<Pair<String, Int>, Double>()

    fun aspect(id: String, lens: Int): Double? = tiles[id]?.takeIf { it.source.lens == lens }?.aspect
        ?: dimensions[id to lens]

    operator fun get(id: String): CameraWallTile? = tiles[id]

    fun show(requested: List<WallSource>) {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || activity.isFinishing) {
            stop()
            return
        }
        // Release retired decoders before asking for a replacement. Reordering cannot restart a healthy source.
        val next = requested.take(HOME_LIMIT)
        tiles.values.toList().filter { it.source !in next }.forEach { tile ->
            tile.aspect?.let { dimensions[tile.source.camera.id to tile.source.lens] = it }
            tiles.remove(tile.source.camera.id)
            tile.stop()
        }
        for (source in next) {
            if (tiles.containsKey(source.camera.id)) continue
            val lane = if (tiles.values.any { it.index == 0 }) 1 else 0
            val tile = CameraWallTile(activity, lane, source, group, refusals, read)
            tiles[source.camera.id] = tile
            tile.start()
        }
    }

    fun retry(tile: CameraWallTile) {
        if (get(tile.source.camera.id) !== tile || tile.error == 0) return
        refusals.retry(tile.source)
        tile.start()
    }

    fun stop() {
        val previous = tiles.values.toList()
        dimensions.clear()
        tiles.clear()
        previous.forEach { it.stop() }
    }
}
