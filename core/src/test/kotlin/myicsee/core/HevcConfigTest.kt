package myicsee.core

import java.util.Base64

fun main() {
    val encoded=listOf("QAEMAf//AWAAAAMAkAAAAwAAAwA8lZgJ","QgEBAWAAAAMAkAAAAwAAAwA8oAoIDxZZWaSTK8BaAgAAAwACAAADAAIQ","RAHBcrRiQA==")
    val nals=encoded.map { Base64.getDecoder().decode(it) }
    val config=HevcConfig.fromNals(nals)!!
    check(config.codedWidth==320 && config.codedHeight==240 && config.width==320 && config.height==240)
    check(config.profile==1 && config.bitDepth==8 && config.level==60)
    val annex=nals.fold(byteArrayOf()){a,n->a+byteArrayOf(0,0,0,1)+n}
    check(HevcConfig.fromAnnexB(annex)==config)
    check(HevcConfig.fromNals(nals.take(2))==null)
    check(HevcConfig.fromNals(listOf(nals[0],nals[1].copyOf(7),nals[2]))==null)
    check(HevcConfig.fromNals(listOf(nals[0],nals[1],nals[2].copyOf().apply{this[2]=0xA0.toByte()}))==null)
    check(HevcConfig.fromNals(listOf(nals[0],nals[1],nals[0]))==null)
    check(HevcConfig.fromAnnexB(annex+byteArrayOf(0,0,0,1,64,1,1))==null)
    check(HevcConfig.sprop(encoded[0],32)!!.contentEquals(nals[0]))
    check(HevcConfig.sprop(encoded[1],32)==null)
    check(HevcConfig.sprop(encoded[0]+",AAAA",32)==null)
    println("HEVC real parameter-set fixture passed")
}
