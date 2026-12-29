package myicsee.app.camera

import android.content.Context

/** Home and Together share a single preference per camera. Never store a host or a stream URI here. */
internal class HomeLenses(context: Context) {
    private val prefs = context.getSharedPreferences("camera_order", Context.MODE_PRIVATE)

    private fun selected() = prefs.getStringSet(SECOND, emptySet()).orEmpty().toSet()

    fun remember(camera: SavedCamera, lens: Int) {
        if (lens !in 0..1 || camera.name == null || camera.host == null) return
        val before = selected()
        val after = if (lens == 1 && camera.dualLens) before + camera.id else before - camera.id
        if (before != after) prefs.edit().putStringSet(SECOND, after).apply()
    }

    /** Only after a successful vault refresh. A temporarily unreadable record is not a deletion. */
    fun restore(cameras: List<SavedCamera>): Map<String, Int> {
        val before = selected()
        val current = cameras.filter { it.id in before }
        val retain = current.filter { it.dualLens || it.name == null || it.host == null }.map { it.id }.toSet()
        if (before != retain) prefs.edit().putStringSet(SECOND, retain).apply()
        return current.filter { it.dualLens && it.name != null && it.host != null }.associate { it.id to 1 }
    }

    private companion object {
        const val SECOND = "home_secondary_ids"
    }
}
