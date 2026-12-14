package myicsee.core

import java.util.Base64

/** Bounded single-layer Main/Main10 parameter-set metadata, not a complete HEVC validator. */
data class HevcConfig(val codedWidth:Int,val codedHeight:Int,val width:Int,val height:Int,val profile:Int,val bitDepth:Int,val level:Int) {
    companion object {
        private fun valid(n:ByteArray,t:Int)=n.size in 3..65536 && (n[0].toInt() and 255)==t*2 && (n[1].toInt() and 255)==1
        fun sprop(value:String,type:Int):ByteArray? {
            if(type !in 32..34 || value.length !in 4..2048 || !value.matches(Regex("[A-Za-z0-9+/]+={0,2}")))return null
            val n=runCatching{Base64.getDecoder().decode(value)}.getOrNull() ?: return null
            return n.takeIf{valid(it,type) && Base64.getEncoder().encodeToString(it).trimEnd('=')==value.trimEnd('=')}
        }
        private fun bits(n:ByteArray):Bits {
            val out=ByteArray(n.size-2);var count=0;var zeros=0
            for(i in 2 until n.size){
                val b=n[i].toInt() and 255
                if(zeros==2){
                    if(b==3){require(i+1<n.size && (n[i+1].toInt() and 255)<=3);zeros=0;continue}
                    require(b>2)
                }
                out[count++]=n[i];zeros=if(b==0)zeros+1 else 0
            }
            return Bits(out.copyOf(count))
        }
        fun fromNals(nals:List<ByteArray>):HevcConfig? = try {
            require(nals.size==3 && nals.indices.all{valid(nals[it],32+it)})
            val vps=bits(nals[0]).read(4)
            val s=bits(nals[1]);require(s.read(4)==vps)
            val sub=s.read(3);require(sub<=6);s.read(1)
            require(s.read(2)==0);s.read(1);val profile=s.read(5);require(profile in 1..2)
            s.skip(80);val level=s.read(8);require(level in setOf(30,60,63,90,93,120,123,150,153,156,180,183,186))
            val profiles=BooleanArray(sub);val levels=BooleanArray(sub)
            for(i in 0 until sub){profiles[i]=s.read(1)!=0;levels[i]=s.read(1)!=0}
            if(sub>0)for(i in sub until 8)require(s.read(2)==0)
            for(i in 0 until sub){if(profiles[i])s.skip(88);if(levels[i])s.skip(8)}
            val id=s.ue(15);require(s.ue(3)==1)
            val w=s.ue(8192);val h=s.ue(8192);require(w>=8&&h>=8)
            var width=w;var height=h
            if(s.read(1)!=0){width-=2*(s.ue(8192)+s.ue(8192));height-=2*(s.ue(8192)+s.ue(8192))}
            require(width>=8&&height>=8)
            val depth=8+s.ue(2);require(8+s.ue(2)==depth && (depth==8 || depth==10 && profile==2))
            val p=bits(nals[2]);p.ue(63);require(p.ue(15)==id)
            HevcConfig(w,h,width,height,profile,depth,level)
        }catch(_:IllegalArgumentException){null}
        fun fromAnnexB(data:ByteArray):HevcConfig? {
            if(data.size !in 21..196620)return null
            fun prefix(i:Int)=i+3<data.size && data[i]==0.toByte() && data[i+1]==0.toByte() && data[i+2]==0.toByte() && data[i+3]==1.toByte()
            if(!prefix(0))return null
            val nals=mutableListOf<ByteArray>();var start=4;var i=4
            while(i<data.size){if(prefix(i)){if(nals.size>=2)return null;nals.add(data.copyOfRange(start,i));start=i+4;i=start}else i++}
            nals.add(data.copyOfRange(start,data.size));return fromNals(nals)
        }
    }
    private class Bits(private val bytes:ByteArray){
        private var position=0
        fun read(n:Int):Int {
            require(n in 0..24 && position+n<=bytes.size*8);var value=0
            repeat(n){value=(value shl 1) or ((bytes[position/8].toInt() ushr (7-position%8)) and 1);position++};return value
        }
        fun skip(n:Int){require(n>=0 && position+n<=bytes.size*8);position+=n}
        fun ue(max:Int):Int {var z=0;while(read(1)==0){require(++z<=16)};val v=(1 shl z)-1+read(z);require(v<=max);return v}
    }
}
