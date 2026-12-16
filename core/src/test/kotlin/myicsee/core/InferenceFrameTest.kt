package myicsee.core

private fun near(a: Float, b: Float) = check(kotlin.math.abs(a - b) < 0.00001f) { "$a != $b" }

fun main() {
    val source = byteArrayOf(1,2,3, 4,5,6, 99,99, 7,8,9, 10,11,12, 99,99)
    val expected = mapOf(
        0 to byteArrayOf(1,2,3,4,5,6,7,8,9,10,11,12),
        90 to byteArrayOf(7,8,9,1,2,3,10,11,12,4,5,6),
        180 to byteArrayOf(10,11,12,7,8,9,4,5,6,1,2,3),
        270 to byteArrayOf(4,5,6,10,11,12,1,2,3,7,8,9)
    )
    for ((rotation, pixels) in expected) {
        val transform = InferenceFrameTransform.create(2,2,rotation,2,2)!!
        val out = ByteArray(12)
        check(transform.writeRgb(source,8,out))
        check(out.contentEquals(pixels)) { "rotation $rotation" }
        val box = transform.toSource(NormalizedBox(0f,0f,.5f,.5f))!!
        val target = when(rotation) {
            0 -> NormalizedBox(0f,0f,.5f,.5f)
            90 -> NormalizedBox(0f,.5f,.5f,1f)
            180 -> NormalizedBox(.5f,.5f,1f,1f)
            else -> NormalizedBox(.5f,0f,1f,.5f)
        }
        check(box == target) { "$rotation $box" }
    }
    val wide = InferenceFrameTransform.create(1920,1080,0,320,320)!!
    check(wide.contentWidth==320 && wide.contentHeight==180 && wide.padTop==70)
    check(wide.toSource(NormalizedBox(0f,0f,1f,.2f))==null)
    val clipped = wide.toSource(NormalizedBox(.25f,.1f,.75f,.5f))!!
    near(clipped.left,.25f); near(clipped.top,0f);near(clipped.bottom,.5f)
    val portrait = InferenceFrameTransform.create(1920,1080,90,320,320)!!
    check(portrait.contentWidth==180 && portrait.padLeft==70)
    check(portrait.toSource(NormalizedBox(0f,0f,.1f,1f))==null)
    val padded = InferenceFrameTransform.create(2,1,0,2,4)!!
    val output = ByteArray(24){127}
    check(padded.writeRgb(source,8,output,42))
    check(output.sliceArray(0..5).all{it==42.toByte()})
    check(output.sliceArray(6..17).contentEquals(byteArrayOf(1,2,3,4,5,6,42,42,42,42,42,42)))
    check(output.sliceArray(18..23).all{it==42.toByte()})
    val unchanged = ByteArray(24){33}
    check(!padded.writeRgb(byteArrayOf(1,2),8,unchanged))
    check(!padded.writeRgb(source,5,unchanged))
    check(!padded.writeRgb(source,Int.MAX_VALUE,unchanged))
    check(!padded.writeRgb(source,8,ByteArray(23)))
    check(unchanged.all{it==33.toByte()})
    check(!InferenceFrameTransform.create(2,2,0,2,2)!!.writeRgb(source,8,source))
    check(wide.toSource(NormalizedBox(Float.NaN,0f,1f,1f))==null)
    check(wide.toSource(NormalizedBox(0f,0f,1.1f,1f))==null)
    check(InferenceFrameTransform.create(0,1080,0,320,320)==null)
    check(InferenceFrameTransform.create(Int.MAX_VALUE,1080,0,320,320)==null)
    check(InferenceFrameTransform.create(1920,1080,45,320,320)==null)
    check(InferenceFrameTransform.create(1920,1080,0,641,320)==null)
    println("Inference frame geometry and RGB fixtures passed")
}
