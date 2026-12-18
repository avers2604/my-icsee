package myicsee.app.camera

import myicsee.core.CameraDiagnostics
import myicsee.core.StorageCapacity
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_COLOR_SECTIONS = 8
private const val MAX_VOLUMES = 64
private const val VALUE_LIMIT = 96

/** Interpret only observed, allowlisted values; never render full raw config. */
internal object DiagnosticValues {
    fun storage(root: Any?): StorageCapacity? {
        val disks = root as? JSONArray ?: return null
        if (disks.length() !in 1..MAX_VOLUMES) return null
        val parts = mutableListOf<Pair<Long, Long>>()
        val valid =
            (0 until disks.length()).all { i ->
                val partitions = disks.optJSONObject(i)?.optJSONArray("Partition")
                partitions != null && appendPartitions(partitions, parts)
            }
        return if (valid) CameraDiagnostics.storage(parts) else null
    }

    private fun appendPartitions(
        rows: JSONArray,
        parts: MutableList<Pair<Long, Long>>,
    ): Boolean {
        if (rows.length() !in 1..(MAX_VOLUMES - parts.size)) return false
        return (0 until rows.length()).all { index ->
            val part = rows.optJSONObject(index)?.let(::partition)
            part != null && parts.add(part)
        }
    }

    private fun partition(p: JSONObject): Pair<Long, Long>? {
        val total = CameraDiagnostics.megabytes(p.opt("TotalSpace")) ?: return null
        val free = CameraDiagnostics.megabytes(p.opt("RemainSpace")) ?: return null
        return total to free
    }

    fun channel(root: Any?): JSONObject? = DvripLightingStatus.channel(root)

    fun image(root: Any?): JSONObject? {
        // Vendor fixtures: one outer channel, then a time-section array.
        val outer = root as? JSONArray ?: return null
        if (outer.length() != 1) return null
        val sections = outer.optJSONArray(0) ?: return null
        if (sections.length() !in 1..MAX_COLOR_SECTIONS) return null
        return sections.optJSONObject(0)?.optJSONObject("VideoColorParam")
    }

    fun number(
        root: JSONObject?,
        key: String,
        min: Int,
        max: Int,
    ) = CameraDiagnostics.integer(root?.opt(key), min, max)

    fun safeText(
        root: JSONObject?,
        key: String,
    ): String? {
        val value = root?.opt(key) as? String ?: return null
        return value.takeIf { it.isNotBlank() && it.length <= VALUE_LIMIT && it.none { c -> c.isISOControl() } }
    }
}
