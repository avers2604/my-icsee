package myicsee.core

fun main() {
    val a = NormalizedBox(.1f, .2f, .4f, .6f)
    val b = NormalizedBox(.2f, .3f, .3f, .4f)
    val zones = DetectionZones(listOf(a), listOf(b))
    val encoded = zones.encode()
    val restored = checkNotNull(DetectionZones.decode(encoded))
    check(restored.encode().contentEquals(encoded))
    val person = LocalDetection(DetectionKind.PERSON, .9f, a)
    check(restored.filter(listOf(person)) == zones.filter(listOf(person)))
    check(DetectionZones.decode(DetectionZones().encode()) != null)
    val max = DetectionZones(List(8) { a }, List(8) { b }).encode()
    check(max.size == 259 && DetectionZones.decode(max) != null)
    for (length in 0 until encoded.size) check(DetectionZones.decode(encoded.copyOf(length)) == null)
    check(DetectionZones.decode(encoded + 0.toByte()) == null)
    check(DetectionZones.decode(encoded.copyOf().apply { this[0] = 2 }) == null)
    check(DetectionZones.decode(encoded.copyOf().apply { this[1] = 9 }) == null)
    check(DetectionZones.decode(encoded.copyOf().apply { this[2] = -1 }) == null)
    check(DetectionZones.decode(encoded.copyOf().apply {
        java.nio.ByteBuffer.wrap(this).putFloat(3, Float.NaN)
    }) == null)
    check(DetectionZones.decode(encoded.copyOf().apply {
        java.nio.ByteBuffer.wrap(this).putFloat(3, .9f)
    }) == null)
    check(DetectionZones.decode(ByteArray(260)) == null)
    println("Detection zone codec fixtures passed")
}
