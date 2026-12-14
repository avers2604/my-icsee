package myicsee.core

import java.io.ByteArrayOutputStream

class HevcDecodeUnit(val bytes:ByteArray,val configuration:ByteArray,val timestamp:Long,val key:Boolean,val reconfigure:Boolean)
/** Conservative IDR-only recovery. Parameter sets are scoped to this stream, never shared. */
class HevcRecoveryGate {
    private val sets=linkedMapOf<Int,ByteArray>()
    private var running=false
    fun reset(){sets.clear();running=false}
    private fun type(n:ByteArray)=(n[0].toInt() ushr 1) and 63
    private fun annex(nals:List<ByteArray>):ByteArray {
        val out=ByteArrayOutputStream()
        for(n in nals){out.write(byteArrayOf(0,0,0,1));out.write(n)}
        return out.toByteArray()
    }
    fun accept(unit:HevcAccessUnit):HevcDecodeUnit? {
        if(unit.discontinuity)reset()
        if(unit.nals.size !in 1..256 || unit.nals.sumOf{it.size.toLong()+4}>HevcRtpAssembler.LIMIT ||
            unit.nals.any{it.size<3 || it[0].toInt() and 129!=0 || it[1].toInt() and 248!=0 || it[1].toInt() and 7==0 || type(it)>40}){reset();return null}
        val incoming=unit.nals.filter{type(it) in 32..34}
        if(incoming.any{it.size>65536} || incoming.groupBy{type(it)}.values.any{v->v.any{!it.contentEquals(v.first())}}){reset();return null}
        for(n in incoming){val t=type(n);if(sets[t]?.contentEquals(n)!=true){running=false;sets[t]=n.copyOf()}}
        val video=unit.nals.filter{type(it) in 0..31}
        if(video.isEmpty() || !(32..34).all{sets.containsKey(it)})return null
        val key=video.all{type(it) in 19..20}
        if(!running&&!key)return null
        val reconfigure=!running
        running=true
        return HevcDecodeUnit(annex(unit.nals),annex((32..34).map{sets.getValue(it)}),unit.timestamp,key,reconfigure)
    }
}
