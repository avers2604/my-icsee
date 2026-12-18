package myicsee.app.camera

private const val MAX_TILES = 4

/** Pure paging model; only the selected cell may own a decoder. */
internal object CameraGridPolicy {
    @JvmStatic fun validMode(mode: Int): Boolean = mode == 1 || mode == 2 || mode == MAX_TILES

    @JvmStatic fun pageStart(
        count: Int,
        selected: Int,
        mode: Int,
    ): Int {
        if (!validMode(mode) || count !in 1..CameraProfile.LIMIT || selected !in 0 until count) return -1
        return selected / mode * mode
    }

    @JvmStatic fun pageTarget(
        count: Int,
        selected: Int,
        mode: Int,
        delta: Int,
    ): Int {
        val start = pageStart(count, selected, mode)
        if (start < 0 || (delta != 1 && delta != -1)) return -1
        val target = start + delta * mode
        return if (target in 0 until count) target else -1
    }

    @JvmStatic fun cell(
        count: Int,
        selected: Int,
        mode: Int,
        slot: Int,
    ): Int {
        val start = pageStart(count, selected, mode)
        if (start < 0 || slot !in 0 until mode) return -1
        val index = start + slot
        return if (index < count) index else -1
    }

    @JvmStatic fun fit(
        width: Int,
        height: Int,
        aspect: Double,
    ): IntArray {
        if (width <= 0 || height <= 0) return intArrayOf(0, 0)
        if (!aspect.isFinite() || aspect <= 0) return intArrayOf(width, height)
        return if (width.toDouble() / height > aspect) {
            intArrayOf(maxOf(1, Math.round(height * aspect).toInt()), height)
        } else {
            intArrayOf(width, maxOf(1, Math.round(width / aspect).toInt()))
        }
    }
}
