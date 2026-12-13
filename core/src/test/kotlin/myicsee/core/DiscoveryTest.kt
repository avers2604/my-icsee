package myicsee.core

fun main() {
    val source = "192.0.2.10"
    fun xml(addresses: String) = """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery"><s:Body><d:ProbeMatches><d:ProbeMatch><d:XAddrs>$addresses</d:XAddrs></d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>"""
    val uri = "http://192.0.2.10:80/onvif/device_service"
    check(DiscoveryParser.parse(xml("$uri $uri").toByteArray(), source).map { it.serviceUrl } == listOf(uri))
    check(DiscoveryParser.parse(xml("http://192.0.2.11/onvif http://user@192.0.2.10/onvif ftp://192.0.2.10/a").toByteArray(), source).isEmpty())
    check(DiscoveryParser.parse(("<!DOCTYPE x [<!ENTITY a SYSTEM 'file:///etc/passwd'>]>" + xml(uri)).toByteArray(), source).isEmpty())
    check(DiscoveryParser.parse(ByteArray(32769), source).isEmpty())
    check(DiscoveryParser.parse("<XAddrs>$uri</XAddrs>".toByteArray(), source).isEmpty())
    check(DiscoveryParser.parse(xml("http://192.0.2.10:99999/onvif").toByteArray(), source).isEmpty())
    println("Discovery tests passed")
}
