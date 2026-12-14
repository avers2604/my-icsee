package myicsee.core

private fun b(vararg v:Int)=ByteArray(v.size){v[it].toByte()}
fun main(){
    fun p(seq:Int,ts:Long,mark:Boolean,vararg data:Int)=HevcRtpPacket(seq,ts,mark,b(*data))
    val a=HevcRtpAssembler()
    check(a.accept(p(65535,1,true,38,1,7))!!.nals.single().contentEquals(b(38,1,7)))
    check(a.accept(p(0,2,false,98,1,147,8))==null)
    check(a.accept(p(1,2,true,98,1,83,9))!!.nals.single().contentEquals(b(38,1,8,9)))
    val ap=a.accept(p(2,3,true,96,1,0,3,64,1,3,0,3,66,1,4))!!
    check(ap.nals.size==2 && ap.nals[1].contentEquals(b(66,1,4)))
    check(a.accept(p(3,4,false,98,1,147,1))==null)
    check(a.accept(p(5,4,true,98,1,83,2))==null)
    check(a.accept(p(6,5,true,38,1,3))!!.discontinuity)
    check(a.accept(p(7,6,true,96,1,0,7,64,1))==null)
    check(a.accept(p(8,7,true,38,1,3))!!.discontinuity)
    check(a.accept(p(9,8,true,98,1,211,4))==null)
    val other=HevcRtpAssembler()
    check(other.accept(p(1,9,true,38,1,9))!!.nals.single().last()==9.toByte())
    val r=HevcRtpPacket.parse(b(128,224,255,255,0,0,0,2,0,0,0,7,38,1,5),96,7L)!!
    check(r.sequence==65535 && r.timestamp==2L && r.marker && r.payload.contentEquals(b(38,1,5)))
    check(HevcRtpPacket.parse(b(128,224,0,1,0,0,0,2,0,0,0,8,38,1,5),96,7L)==null)
    check(HevcRtpPacket.parse(b(160,224,0,1,0,0,0,2,0,0,0,7,38,1,0),96,7L)==null)
    println("HEVC RTP fixtures passed")
}
