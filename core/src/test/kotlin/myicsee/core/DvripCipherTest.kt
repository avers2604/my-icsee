package myicsee.core

fun main() {
    val plain = "{\"Ret\":100}\n\u0000".toByteArray()
    val expected = "hqLa9GvLz9T8HPfpjVOxxw==\u0000".toByteArray()
    check(DvripCipher.encode(plain).contentEquals(expected))
    check(DvripCipher.decode(expected).contentEquals(plain))
    for (n in listOf(1, 13, 14, 15, 16, 17, 100, 16000)) {
        val input = ("{\"x\":\"" + "a".repeat(n) + "\"}\n\u0000").toByteArray()
        check(DvripCipher.decode(DvripCipher.encode(input)).contentEquals(input))
    }
    for (bad in listOf(byteArrayOf(), expected.copyOf(expected.size - 1), "not-base64!\u0000".toByteArray(), "AAAA\u0000".toByteArray(), ByteArray(32769))) {
        check(runCatching { DvripCipher.decode(bad) }.isFailure)
    }
    check(runCatching { DvripCipher.encode(ByteArray(32768)) }.isFailure)
    println("DVRIP cipher checks passed")
}
