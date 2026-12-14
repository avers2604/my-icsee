package myicsee.core

import java.net.URI
import kotlin.random.Random

/** Synthetic offline JSON and endpoint-policy mutations. */
fun main(){
    val random=Random(1207)
    val json="""{"Ret":100,"Name":"Fixture","Data":[true,null,{"n":-1.25e+2}]}"""
    val sender="192.168.1.20"
    val endpoint="http://192.168.1.20:80/onvif/device_service"
    val policy=checkNotNull(OnvifTransportPolicy.approve(sender,endpoint,7L))
    check(DvripJsonGuard.valid(json))
    fun mutate(s:String):String=when(random.nextInt(4)){
        0->s.take(random.nextInt(s.length+1))
        1->s.toCharArray().apply{repeat(random.nextInt(1,5)){this[random.nextInt(size)]=random.nextInt(65536).toChar()}}.concatToString()
        2->s+random.nextInt(65536).toChar()
        else->buildString{repeat(random.nextInt(0,128)){append(random.nextInt(128).toChar())}}
    }
    repeat(3000){
        val input=mutate(json)
        val accepted=DvripJsonGuard.valid(input)
        check(accepted==DvripJsonGuard.valid(input))
        if(accepted){check(input.trim().startsWith('{') && input.trim().endsWith('}'));check(!DvripJsonGuard.valid(input+"{}"))}
        val uri=mutate(endpoint)
        check(!policy.allows(uri,8L))
        if(policy.allows(uri,7L)){
            val parsed=URI(uri)
            check(parsed.host==sender && parsed.scheme=="http" && parsed.port in listOf(-1,80))
            check(parsed.rawUserInfo==null && parsed.rawQuery==null && parsed.rawFragment==null)
            check(parsed.rawPath==parsed.normalize().rawPath && '%' !in parsed.rawPath)
        }
        val bytes=random.nextInt(-1,65538)
        val status=random.nextInt(100,600)
        check(policy.acceptResponse(status,bytes)==(status==200 && bytes in 1..65536))
    }
    check(!DvripJsonGuard.valid("""{"a":1,"\u0061":2}"""))
    check(!DvripJsonGuard.valid("""{"a":"\ud800"}"""))
    check(!DvripJsonGuard.valid("{"+" ".repeat(DvripJsonGuard.MAX_CHARS)+"}"))
    check(!DvripJsonGuard.valid("{\"x\":"+"[".repeat(21)+"0"+"]".repeat(21)+"}"))
    check(!DvripJsonGuard.valid("{\"x\":["+List(512){"{}"}.joinToString(",")+"]}"))
    for(other in listOf("http://192.168.1.21/onvif","http://192.168.1.20:81/onvif","https://192.168.1.20/onvif","http://192.168.1.20/onvif?x=1","http://192.168.1.20/a/../onvif"))check(!policy.allows(other,7L))
    for(path in listOf("/a/../onvif","/./onvif","//onvif","/a//onvif","/%2e%2e/onvif","/%2Fonvif","/../onvif","/камерa")){
        check(!policy.allows("http://$sender$path",7L))
        check(OnvifTransportPolicy.approve(sender,"http://$sender$path",7L)==null)
    }
    println("DVRIP JSON and ONVIF policy: 6000 deterministic mutations passed (seed 1207)")
}
