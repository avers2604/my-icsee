package myicsee.core

data class StorageCapacity(val totalMb:Long,val freeMb:Long)
object CameraDiagnostics {
    @JvmStatic fun integer(value:Any?,min:Int,max:Int):Int? {
        val n=when(value){is Int->value.toLong();is Long->value;else->return null}
        return n.takeIf{it in min.toLong()..max.toLong()}?.toInt()
    }
    @JvmStatic fun megabytes(value:Any?):Long? {
        if(value !is String || !value.matches(Regex("0[xX][0-9a-fA-F]{1,8}")))return null
        return value.substring(2).toLongOrNull(16)
    }
    @JvmStatic fun storage(partitions:List<Pair<Long,Long>>):StorageCapacity? {
        if(partitions.size !in 1..64)return null
        var total=0L;var free=0L
        for((capacity,remaining) in partitions){
            if(capacity !in 0L..0xffffffffL||remaining !in 0L..capacity)return null
            total+=capacity;free+=remaining
        }
        return if(total>0) StorageCapacity(total,free) else null
    }
}
