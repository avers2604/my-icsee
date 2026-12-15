package myicsee.core

import java.time.LocalDateTime

sealed interface XmArchiveUnit {
    data class Video(val bytes: ByteArray, val codec: String, val fps: Int, val width: Int, val height: Int, val cameraTime: LocalDateTime?) : XmArchiveUnit
    data class Alaw(val bytes: ByteArray) : XmArchiveUnit
    data class Metadata(val type: Int, val bytes: ByteArray) : XmArchiveUnit
    data object UnsupportedAudio : XmArchiveUnit
}

/** Adapted from Icsee-android XmMediaDemuxer (MIT). Network chunks need not be complete pictures. */
class XmArchiveDemuxer(private val allowLeadingPartial: Boolean = false, private val emit: (XmArchiveUnit) -> Unit) {
    private var synced = !allowLeadingPartial
    var discardedPrefixBytes = 0L
        private set
    private var pending = ByteArray(0)
    private var pendingSize = 0
    private var codec: String? = null
    private var fps = 0
    private var width = 0
    private var height = 0
    private var stopped = false
    val bufferedBytes get() = pendingSize
    internal val retainedBufferCapacity get() = pending.size
    fun stop() { stopped = true; pending = ByteArray(0); pendingSize = 0 }

    private fun append(bytes: ByteArray) {
        val required = pendingSize + bytes.size
        if (required > pending.size) {
            val capacity = maxOf(required, maxOf(4096, pending.size * 2)).coerceAtMost(MAX_UNIT_BYTES + 65536)
            pending = pending.copyOf(capacity)
        }
        bytes.copyInto(pending, pendingSize)
        pendingSize = required
    }

    private fun discard(count: Int) {
        if (count == 0) return
        val remaining = pendingSize - count
        // Keep modest reusable capacity, but release large arrays once mostly consumed.
        if (pending.size > 131072 && remaining <= 131072 && remaining <= pending.size / 4) {
            pending = ByteArray(maxOf(4096, remaining)).also { pending.copyInto(it, 0, count, pendingSize) }
        } else if (remaining > 0) {
            pending.copyInto(pending, 0, count, pendingSize)
        }
        pendingSize = remaining
    }

    fun feed(bytes: ByteArray) {
        if (stopped) return
        require(bytes.size <= MAX_UNIT_BYTES && pendingSize.toLong() + bytes.size <= MAX_UNIT_BYTES + 65536L) { "XM buffer limit" }
        append(bytes)
        if (!synced) {
            var start = -1
            for (i in 0..(pendingSize-16)) {
                fun u(n:Int)=pending[i+n].toInt() and 255
                if(u(0)!=0||u(1)!=0||u(2)!=1||u(3)!=0xfc)continue
                fun le(n:Int)=(0..3).fold(0L){v,k->v or (u(n+k).toLong() shl (8*k))}
                if((u(4) and 15) !in 2..3||(u(5) and 31)==0||
                    (u(6) or ((u(4) and 0x30) shl 4))==0||(u(7) or ((u(4) and 0xc0) shl 2))==0||
                    le(12) !in 1..MAX_UNIT_BYTES.toLong()||unpackTime(le(8))==null)continue
                start=i;break
            }
            val skip=if(start>=0)start else (pendingSize-15).coerceAtLeast(0)
            discardedPrefixBytes+=skip
            require(discardedPrefixBytes<=4L*1024*1024){"XM startup synchronization limit"}
            discard(skip)
            if(start<0)return
            synced=true
        }
        var offset = 0
        while (pendingSize - offset >= 8) {
            fun u(i: Int) = pending[offset + i].toInt() and 255
            if (u(0)==0 && u(1)==0 && u(2)==0 && u(3)==1) offset++
            if (pendingSize-offset < 8) break
            require(u(0)==0 && u(1)==0 && u(2)==1) { "Invalid XM marker" }
            val marker = u(3)
            val header = when(marker) { 0xfc -> 16; 0xfd,0xfa,0xf9 -> 8; else -> error("Unknown XM marker") }
            if (pendingSize-offset < header) break
            fun le(i: Int) = (0..3).fold(0L) { value, n -> value or (u(i+n).toLong() shl (8*n)) }
            val length = if(marker==0xfa || marker==0xf9) (u(6) or (u(7) shl 8)).toLong() else le(if(marker==0xfc) 12 else 4)
            require(length in 1..MAX_UNIT_BYTES.toLong()) { "Invalid XM unit length" }
            if (pendingSize-offset < header+length) break
            val end = offset+header+length.toInt()
            val payload = pending.copyOfRange(offset+header,end)
            val unit = when(marker) {
                0xfc -> {
                    codec = when(u(4) and 15) { 2 -> "video/avc"; 3 -> "video/hevc"; else -> error("Unsupported XM codec") }
                    fps = u(5) and 31
                    width = (u(6) or ((u(4) and 0x30) shl 4))*8
                    height = (u(7) or ((u(4) and 0xc0) shl 2))*8
                    require(fps in 1..31 && width in 8..8192 && height in 8..8192) { "Invalid XM video configuration" }
                    val date = requireNotNull(unpackTime(le(8))){"Invalid XM timestamp"}
                    XmArchiveUnit.Video(payload,checkNotNull(codec),fps,width,height,date)
                }
                0xfd -> XmArchiveUnit.Video(payload,checkNotNull(codec),fps,width,height,null)
                0xfa -> if(u(4)==14 && u(5)==2) XmArchiveUnit.Alaw(payload) else XmArchiveUnit.UnsupportedAudio
                else -> XmArchiveUnit.Metadata(u(4),payload)
            }
            emit(unit)
            if(stopped) return
            offset=end
        }
        discard(offset)
    }
    fun finish() { require(synced && pendingSize == 0) { "Incomplete XM media unit" } }
    companion object {
        const val MAX_UNIT_BYTES = 2*1024*1024
        private fun unpackTime(t:Long):LocalDateTime? = runCatching {
            LocalDateTime.of(2000+((t ushr 26) and 63).toInt(),((t ushr 22) and 15).toInt(),((t ushr 17) and 31).toInt(),((t ushr 12) and 31).toInt(),((t ushr 6) and 63).toInt(),(t and 63).toInt())
        }.getOrNull()
    }
}
