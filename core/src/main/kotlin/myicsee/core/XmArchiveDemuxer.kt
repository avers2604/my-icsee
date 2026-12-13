package myicsee.core

import java.time.LocalDateTime

sealed interface XmArchiveUnit {
    data class Video(val bytes: ByteArray, val codec: String, val fps: Int, val width: Int, val height: Int, val cameraTime: LocalDateTime?) : XmArchiveUnit
    data class Alaw(val bytes: ByteArray) : XmArchiveUnit
    data class Metadata(val type: Int, val bytes: ByteArray) : XmArchiveUnit
    data object UnsupportedAudio : XmArchiveUnit
}

/** Adapted from Icsee-android XmMediaDemuxer (MIT). Network chunks need not be complete pictures. */
class XmArchiveDemuxer(private val emit: (XmArchiveUnit) -> Unit) {
    private var pending = ByteArray(0)
    private var codec: String? = null
    private var fps = 0
    private var width = 0
    private var height = 0
    private var stopped = false
    val bufferedBytes get() = pending.size
    fun stop() { stopped = true; pending = ByteArray(0) }

    fun feed(bytes: ByteArray) {
        if (stopped) return
        require(bytes.size <= MAX_UNIT_BYTES && pending.size.toLong() + bytes.size <= MAX_UNIT_BYTES + 65536L) { "XM buffer limit" }
        pending += bytes
        var offset = 0
        while (pending.size - offset >= 8) {
            fun u(i: Int) = pending[offset + i].toInt() and 255
            if (u(0)==0 && u(1)==0 && u(2)==0 && u(3)==1) offset++
            if (pending.size-offset < 8) break
            require(u(0)==0 && u(1)==0 && u(2)==1) { "Invalid XM marker" }
            val marker = u(3)
            val header = when(marker) { 0xfc -> 16; 0xfd,0xfa,0xf9 -> 8; else -> error("Unknown XM marker") }
            if (pending.size-offset < header) break
            fun le(i: Int) = (0..3).fold(0L) { value, n -> value or (u(i+n).toLong() shl (8*n)) }
            val length = if(marker==0xfa || marker==0xf9) (u(6) or (u(7) shl 8)).toLong() else le(if(marker==0xfc) 12 else 4)
            require(length in 1..MAX_UNIT_BYTES.toLong()) { "Invalid XM unit length" }
            if (pending.size-offset < header+length) break
            val end = offset+header+length.toInt()
            val payload = pending.copyOfRange(offset+header,end)
            val unit = when(marker) {
                0xfc -> {
                    codec = when(u(4) and 15) { 2 -> "video/avc"; 3 -> "video/hevc"; else -> error("Unsupported XM codec") }
                    fps = u(5) and 31
                    width = (u(6) or ((u(4) and 0x30) shl 4))*8
                    height = (u(7) or ((u(4) and 0xc0) shl 2))*8
                    require(fps in 1..31 && width in 8..8192 && height in 8..8192) { "Invalid XM video configuration" }
                    val t = le(8)
                    val date = LocalDateTime.of(2000+((t ushr 26) and 63).toInt(),((t ushr 22) and 15).toInt(),((t ushr 17) and 31).toInt(),((t ushr 12) and 31).toInt(),((t ushr 6) and 63).toInt(),(t and 63).toInt())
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
        if(offset>0) pending=pending.copyOfRange(offset,pending.size)
    }
    fun finish() { require(pending.isEmpty()) { "Incomplete XM media unit" } }
    companion object { const val MAX_UNIT_BYTES = 2*1024*1024 }
}
