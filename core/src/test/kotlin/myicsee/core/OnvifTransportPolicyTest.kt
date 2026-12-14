package myicsee.core

fun main() {
    val origin = "http://192.168.1.20:8080/onvif/device_service"
    val guard = checkNotNull(OnvifTransportPolicy.approve("192.168.1.20", origin, 7L))
    check(guard.allows(origin, 7L))
    check(guard.allows("http://192.168.1.20:8080/onvif/media", 7L))
    check(!guard.allows(origin, 8L))
    for (url in listOf("http://camera.local:8080/onvif/media", "http://192.168.1.21:8080/onvif/media", "http://192.168.1.20:80/onvif/media", "http://user:pass@192.168.1.20:8080/onvif/media", "http://192.168.1.20:8080/onvif/media?x=1", "http://192.168.1.20:8080/onvif/media#x", "https://192.168.1.20:8080/onvif/media", "http://192.168.1.20:8080/onvif/../x")) check(!guard.allows(url, 7L))
    check(OnvifTransportPolicy.approve("camera.local", origin, 7L) == null)
    check(OnvifTransportPolicy.approve("8.8.8.8", "http://8.8.8.8/onvif", 7L) == null)
    check(OnvifTransportPolicy.approve("192.168.1.21", origin, 7L) == null)
    check(guard.acceptResponse(200, 65536)); check(!guard.acceptResponse(302, 10)); check(!guard.acceptResponse(401, 10)); check(!guard.acceptResponse(200, 65537)); check(!guard.acceptResponse(200, 0))
    println("K06 ONVIF transport policy checks passed")
}
