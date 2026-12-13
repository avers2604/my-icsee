package myicsee.app.camera

import myicsee.core.CameraDiagnostics
import myicsee.core.StorageCapacity
import org.json.JSONArray
import org.json.JSONObject

/** Interpret only observed, allowlisted values; never render full raw config. */
internal object DiagnosticValues {
    fun storage(root:Any?):StorageCapacity? {
        val disks=root as? JSONArray?:return null
        if(disks.length() !in 1..64)return null
        val parts=mutableListOf<Pair<Long,Long>>()
        for(i in 0 until disks.length()){
            val partitions=disks.optJSONObject(i)?.optJSONArray("Partition")?:return null
            if(partitions.length() !in 1..64)return null
            for(j in 0 until partitions.length()){
                if(parts.size>=64)return null
                val p=partitions.optJSONObject(j)?:return null
                val total=CameraDiagnostics.megabytes(p.opt("TotalSpace"))?:return null
                val free=CameraDiagnostics.megabytes(p.opt("RemainSpace"))?:return null
                parts.add(total to free)
            }
        }
        return CameraDiagnostics.storage(parts)
    }
    fun channel(root:Any?):JSONObject?=DvripLightingStatus.channel(root)
    fun image(root:Any?):JSONObject? {
        // Vendor fixtures: one outer channel, then a time-section array.
        val outer=root as? JSONArray?:return null
        if(outer.length()!=1)return null
        val sections=outer.optJSONArray(0)?:return null
        if(sections.length() !in 1..8)return null
        return sections.optJSONObject(0)?.optJSONObject("VideoColorParam")
    }
    fun number(root:JSONObject?,key:String,min:Int,max:Int)=CameraDiagnostics.integer(root?.opt(key),min,max)
    fun safeText(root:JSONObject?,key:String):String? {
        val value=root?.opt(key) as? String?:return null
        return value.takeIf{it.isNotBlank()&&it.length<=96&&it.none{c->c.isISOControl()}}
    }
}
