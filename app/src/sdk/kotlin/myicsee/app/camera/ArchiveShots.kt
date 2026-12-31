package myicsee.app.camera

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import java.time.LocalDateTime

/** A bounded in-memory contact sheet of explicitly previewed moments in this SDK session. */
internal class ArchiveShots {
    private val cache = linkedMapOf<LocalDateTime, Bitmap>()
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0

    fun items() = cache.entries.map { it.key to it.value }.asReversed()
    fun invalidate() {
        generation++
        main.removeCallbacksAndMessages(null)
    }
    fun clear() {
        invalidate()
        cache.clear()
    }

    private fun surface(node: View): View? {
        if (!node.isShown || node.width <= 0 || node.height <= 0) return null
        if (node is SurfaceView || node is TextureView) return node
        if (node is ViewGroup) for (i in node.childCount - 1 downTo 0) surface(node.getChildAt(i))?.let { return it }
        return null
    }

    fun capture(video: ViewGroup, time: LocalDateTime, ready: () -> Boolean, changed: () -> Unit) {
        val token = generation
        main.postDelayed({
            if (token != generation || !ready()) return@postDelayed
            val view = surface(video) ?: return@postDelayed
            val height = (160L * view.height / view.width).coerceIn(32L, 240L).toInt()
            fun accept(image: Bitmap) {
                if (token != generation || !ready()) return
                cache.remove(time)
                cache[time] = image
                if (cache.size > 12) cache.remove(cache.keys.first())
                changed()
            }
            runCatching {
                if (view is TextureView) view.getBitmap(160, height)?.let(::accept)
                if (view is SurfaceView && view.holder.surface.isValid) {
                    val small = Bitmap.createBitmap(160, height, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(view, small, { result -> if (result == PixelCopy.SUCCESS) accept(small) }, main)
                }
            }
        }, 400)
    }
}
