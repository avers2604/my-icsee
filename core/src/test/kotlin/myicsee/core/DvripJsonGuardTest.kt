package myicsee.core

fun main() {
    val good = listOf(
        "{}", " \r\n{\"Ret\":100,\"Name\":\"Camera.Param\"}\t",
        "{\"a\":{\"a\":true},\"b\":[null,false,0,-0,1.25,1e+2,-1E-2]}",
        "{\"a\\\"b\":\"\\u0041\\n\\t\\\\\\/\"}",
        "{\"a\":1,\"b\":2}", "{\"outer\":[{\"a\":1},{\"a\":2}]}",
        "{\"emoji\":\"😀\"}", "{\"emoji\":\"\\uD83D\\uDE00\"}",
        "{\"a\":" + "[".repeat(19) + "0" + "]".repeat(19) + "}",
        "{\"a\":[" + List(510) { "{}" }.joinToString(",") + "]}",
        "{\"a\":\"" + "x".repeat(32760) + "\"}"
    )
    val bad = listOf(
        "", "[]", "null", "{}{}", "{}x", "{a:1}", "{'a':1}", "{\"a\":1,}",
        "{\"a\": [1,]}", "{\"a\":1 \"b\":2}", "{\"a\":1,\"a\":2}",
        "{\"a\":1,\"\\u0061\":2}", "{\"x\":{\"a\":1,\"a\":2}}",
        "{\"a\":01}", "{\"a\":+1}", "{\"a\":1.}", "{\"a\":1e}", "{\"a\":-}",
        "{\"a\":NaN}", "{\"a\":Infinity}", "{\"a\":True}", "{\"a\":truex}",
        "{\"a\":\"\\x\"}", "{\"a\":\"\\uZZZZ\"}", "{\"a\":\"\\u123\"}",
        "{\"a\":\"line\nfeed\"}", "{\"a\":\"\\uD800\"}", "{\"a\":\"\\uDC00\"}",
        "{\"a\":/*x*/1}", "{\"a\":1}\u0000", "{\"a\":1}\u00a0",
        "{\"a\":" + "[".repeat(20) + "0" + "]".repeat(20) + "}",
        "{\"a\":[" + List(511) { "{}" }.joinToString(",") + "]}",
        "{\"a\":\"" + "x".repeat(32761) + "\"}"
    )
    good.forEachIndexed { index, value -> check(DvripJsonGuard.valid(value)) { "valid case $index" } }
    bad.forEachIndexed { index, value -> check(!DvripJsonGuard.valid(value)) { "invalid case $index" } }
    println("DvripJsonGuard: ${good.size + bad.size} checks passed")
}
