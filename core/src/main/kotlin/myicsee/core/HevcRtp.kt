package myicsee.core

class HevcRtpPacket(val sequence:Int,val timestamp:Long,val marker:Boolean,val payload:ByteArray){
    companion object {
        fun parse(bytes:ByteArray, payloadType:Int, ssrc:Long):HevcRtpPacket? {
            if(bytes.size !in 14..65535 || payloadType !in 0..127 || ssrc !in 0..0xffffffffL)return null
            fun u(i:Int)=bytes[i].toInt() and 255
            fun u32(i:Int)=(0..3).fold(0L){n,j->(n shl 8) or u(i+j).toLong()}
            if(u(0) ushr 6 !=2 || u(1) and 127 !=payloadType || u32(8)!=ssrc)return null
            var start=12+4*(u(0) and 15)
            if(start>bytes.size)return null
            if(u(0) and 16 !=0){
                if(start+4>bytes.size)return null
                start+=4+4*((u(start+2) shl 8) or u(start+3))
            }
            val padding=if(u(0) and 32 !=0)u(bytes.lastIndex) else 0
            if(u(0) and 32 !=0 && padding==0)return null
            val end=bytes.size-padding
            if(end-start<2)return null
            return HevcRtpPacket((u(2) shl 8) or u(3),u32(4),u(1) and 128 !=0,bytes.copyOfRange(start,end))
        }
    }
}
class HevcAccessUnit(val timestamp:Long,val nals:List<ByteArray>,val discontinuity:Boolean)

/** RFC 7798 single-layer, DONL disabled, ordered RTP over TCP. One assembler per SSRC. */
class HevcRtpAssembler {
    private var next:Int?=null
    private var timestamp:Long?=null
    private var dropped:Long?=null
    private var completed:Long?=null
    private var discontinuity=false
    private val nals=mutableListOf<ByteArray>()
    private var total=0
    private var fragment: FragmentBuffer? = null
    private var spareFragment: FragmentBuffer? = null
    private var header = -1
    internal val retainedFragmentCapacity get() = spareFragment?.capacity ?: 0

    private fun recycleFragment() {
        val current = fragment
        fragment = null
        header = -1
        if (current != null && current.capacity <= 131072) {
            current.reset()
            spareFragment = current
        }
    }

    private fun clear(){nals.clear();total=0;recycleFragment();timestamp=null}

    /** One active buffer and at most one small spare; emitted NALs own exact-sized arrays. */
    private class FragmentBuffer {
        private var bytes = ByteArray(1024)
        var size = 0
            private set
        val capacity get() = bytes.size
        fun reset() { size = 0 }
        fun start(first: Int, second: Int) {
            bytes[0] = first.toByte()
            bytes[1] = second.toByte()
            size = 2
        }
        fun append(source: ByteArray, offset: Int) {
            val length = source.size - offset
            require(length <= LIMIT - size)
            val needed = size + length
            if (needed > bytes.size) {
                bytes = bytes.copyOf(maxOf(needed, bytes.size * 2).coerceAtMost(LIMIT))
            }
            source.copyInto(bytes, size, offset)
            size = needed
        }
        fun snapshot(): ByteArray = bytes.copyOf(size)
    }
    private fun reject(ts:Long):HevcAccessUnit? {clear();dropped=ts;discontinuity=true;return null}
    private fun u(b:Byte)=b.toInt() and 255
    private fun valid(n:ByteArray)=n.size>=3 && u(n[0]) and 129==0 && u(n[1]) and 248==0 && u(n[1]) and 7!=0
    private fun type(n:ByteArray)=(u(n[0]) ushr 1) and 63
    private fun add(n:ByteArray){
        require(valid(n) && type(n)<=40 && nals.size<256 && n.size+4<=LIMIT-total)
        nals.add(n);total+=n.size+4
    }
    fun accept(p:HevcRtpPacket):HevcAccessUnit? {
        if(p.sequence !in 0..65535 || p.timestamp !in 0..0xffffffffL)return reject(p.timestamp)
        val expected=next;next=(p.sequence+1) and 65535
        if(expected!=null && expected!=p.sequence)return reject(p.timestamp)
        if(dropped==p.timestamp || completed==p.timestamp)return null
        if(timestamp!=null && timestamp!=p.timestamp){clear();discontinuity=true}
        dropped=null;timestamp=p.timestamp
        val n=p.payload
        if(n.size !in 3..65535 || !valid(n))return reject(p.timestamp)
        try {
            when(val t=type(n)){
                in 0..40->{require(fragment==null);add(n.copyOf())}
                48->{
                    require(fragment==null);var i=2;var count=0
                    while(i<n.size){
                        require(i+2<=n.size);val len=(u(n[i]) shl 8) or u(n[i+1]);i+=2
                        require(len>=3 && len<=n.size-i);add(n.copyOfRange(i,i+len));i+=len;count++
                    }
                    require(count>=2)
                }
                49->{
                    require(n.size>=4);val h=u(n[2]);val start=h and 128!=0;val end=h and 64!=0;val nt=h and 63
                    require(nt<=40 && !(start&&end))
                    val first = (u(n[0]) and 129) or (nt shl 1)
                    val second = u(n[1])
                    val packedHeader = (first shl 8) or second
                    if (start) {
                        require(fragment == null)
                        header = packedHeader
                        fragment = (spareFragment ?: FragmentBuffer()).also { it.start(first, second) }
                        spareFragment = null
                    }
                    val f = requireNotNull(fragment)
                    require(header == packedHeader && n.size - 3 <= LIMIT - total - 4 - f.size)
                    f.append(n, 3)
                    if (end) {
                        add(f.snapshot())
                        recycleFragment()
                    }
                }
                else->throw IllegalArgumentException("Unsupported NAL type $t")
            }
            if(!p.marker)return null
            require(fragment==null && nals.isNotEmpty())
            val result=HevcAccessUnit(p.timestamp,nals.toList(),discontinuity)
            clear();completed=p.timestamp;discontinuity=false;return result
        }catch(_:IllegalArgumentException){return reject(p.timestamp)}
    }
    companion object { const val LIMIT=2*1024*1024 }
}
