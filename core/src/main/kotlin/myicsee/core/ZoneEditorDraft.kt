package myicsee.core

private const val MAX_ZONES = 8
private const val MIN_EXTENT = .02f

enum class ZoneKind { INCLUDE, EXCLUDE }

/** UI-thread-only draft. A saved snapshot never changes when the draft is edited. */
class ZoneEditorDraft(
    initial: DetectionZones,
) {
    private val included = initial.boxes(ZoneKind.INCLUDE).toMutableList()
    private val excluded = initial.boxes(ZoneKind.EXCLUDE).toMutableList()

    private fun list(kind: ZoneKind) = if (kind == ZoneKind.INCLUDE) included else excluded

    fun boxes(kind: ZoneKind): List<NormalizedBox> = list(kind).toList()

    fun add(
        kind: ZoneKind,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ): Boolean {
        if (list(kind).size >= MAX_ZONES) return false
        val box = NormalizedBox(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2))
        if (!box.valid() || box.right - box.left < MIN_EXTENT || box.bottom - box.top < MIN_EXTENT) return false
        list(kind).add(box)
        return true
    }

    fun removeLast(kind: ZoneKind): Boolean {
        if (list(kind).isEmpty()) return false
        list(kind).removeAt(list(kind).lastIndex)
        return true
    }

    fun clear() {
        included.clear()
        excluded.clear()
    }

    fun snapshot() = DetectionZones(included, excluded)
}
