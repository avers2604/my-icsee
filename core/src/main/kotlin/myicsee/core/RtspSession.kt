package myicsee.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

enum class RtspPhase { NEW, DESCRIBED, SETUP, PLAYING, CLOSED, FAILED }
enum class RtspOutcome { OK, RETRY, FAILED }
class RtspRequest internal constructor(private val wire: String) {
    fun bytes() = wire.toByteArray(Charsets.US_ASCII)
    override fun toString() = "RtspRequest(redacted)"
}

/** Video and optional audio track, one outstanding request; caller owns a bound socket and all deadlines. */
class RtspSession(origin: String, private val user: String, private val password: String,
                  private val allowBasic: Boolean = false, private val nonceSource: () -> String = {
                      ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
                  }) : AutoCloseable {
    private val root = requireNotNull(RtspEndpoint.parse(origin))
    private val origin = root.toASCIIString()
    var phase = RtspPhase.NEW; private set
    private var cseq = 0
    private var pending: String? = null
    private var sessionId: String? = null
    var sessionTimeoutSeconds=60;private set
    private var setupChannels=0
    private var audioConfigured=false
    private var challenged = false
    private var auth: Auth? = null
    private var count = 0
    init { require(user.length <= 128 && password.length <= 256 && user.all { it.code in 33..126 && it !in ":\"\\" } && password.all { it.code in 32..126 } && (user.isNotEmpty() || password.isEmpty())) }
    private class Auth(val scheme:String,val realm:String,val nonce:String="",val algorithm:String="MD5",val qop:Boolean=false,val opaque:String?=null)
    private fun challenge(value:String):Auth? {
        if(value.length>1024 || value.any{it.code !in 32..126} || user.isEmpty())return null
        val scheme=value.substringBefore(' '); val rest=value.substringAfter(' ', "")
        val fields=linkedMapOf<String,String>()
        val pattern=Regex("""\s*([A-Za-z][A-Za-z0-9-]*)\s*=\s*(?:"([ !#-\[\]-~]*)"|([A-Za-z0-9._-]+))\s*(,|$)""")
        var offset=0
        while(offset<rest.length){
            val m=pattern.find(rest,offset)?.takeIf{it.range.first==offset} ?: return null
            val key=m.groupValues[1].lowercase(Locale.ROOT)
            if(fields.put(key,m.groups[2]?.value ?: m.groupValues[3])!=null)return null
            offset=m.range.last+1
            if(m.groupValues[4]=="," && offset==rest.length)return null
        }
        val realm=fields["realm"]?.takeIf{it.isNotEmpty()} ?: return null
        if(scheme.equals("Basic",true))return if(allowBasic && fields.keys==setOf("realm"))Auth("Basic",realm) else null
        if(!scheme.equals("Digest",true) || fields.keys.any{it !in setOf("realm","nonce","algorithm","qop","opaque")})return null
        val nonce=fields["nonce"]?.takeIf{it.isNotEmpty()} ?: return null
        val algorithm=(fields["algorithm"] ?: "MD5").uppercase(Locale.ROOT)
        if(algorithm !in setOf("MD5","SHA-256") || fields["qop"]?.let{it!="auth"}==true)return null
        return Auth("Digest",realm,nonce,algorithm,fields.containsKey("qop"),fields["opaque"])
    }
    private fun authorization(method:String,url:String):String? {
        val a=auth ?: return null
        if(a.scheme=="Basic")return "Basic "+Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.US_ASCII))
        fun hash(s:String)=MessageDigest.getInstance(a.algorithm).digest(s.toByteArray(Charsets.US_ASCII)).joinToString(""){"%02x".format(it.toInt() and 255)}
        val ha1=hash("$user:${a.realm}:$password");val ha2=hash("$method:$url")
        val nc=String.format(Locale.ROOT,"%08x",++count)
        val cn=if(a.qop)nonceSource().also{require(it.matches(Regex("[0-9a-f]{16,64}")))} else ""
        val response=hash(if(a.qop)"$ha1:${a.nonce}:$nc:$cn:auth:$ha2" else "$ha1:${a.nonce}:$ha2")
        return "Digest username=\"$user\", realm=\"${a.realm}\", nonce=\"${a.nonce}\", uri=\"$url\", response=\"$response\", algorithm=${a.algorithm}" +
            (if(a.qop)", qop=auth, nc=$nc, cnonce=\"$cn\"" else "") + (a.opaque?.let{", opaque=\"$it\""} ?: "")
    }
    private fun request(method:String,url:String,extra:String=""):RtspRequest {
        check(pending==null && phase !in setOf(RtspPhase.CLOSED,RtspPhase.FAILED))
        val header=authorization(method,url)
        val next=++cseq;pending=method
        return RtspRequest("$method $url RTSP/1.0\r\nCSeq: $next\r\n"+extra+
            (sessionId?.let{"Session: $it\r\n"} ?: "")+(header?.let{"Authorization: $it\r\n"} ?: "")+"\r\n")
    }
    fun describe():RtspRequest {check(phase==RtspPhase.NEW);return request("DESCRIBE",origin,"Accept: application/sdp\r\n")}
    fun setup(track:String):RtspRequest {
        check(phase==RtspPhase.DESCRIBED)
        val u=requireNotNull(RtspEndpoint.parse(track));require(RtspEndpoint.samePeer(u,root))
        return request("SETUP",u.toASCIIString(),"Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n")
    }
    fun setupAudio(track:String):RtspRequest {
        check(phase==RtspPhase.SETUP && !audioConfigured)
        val u=requireNotNull(RtspEndpoint.parse(track));require(RtspEndpoint.samePeer(u,root))
        val next=request("SETUP",u.toASCIIString(),"Transport: RTP/AVP/TCP;unicast;interleaved=2-3\r\n")
        setupChannels=2
        return next
    }
    fun play():RtspRequest {check(phase==RtspPhase.SETUP);return request("PLAY",origin)}
    fun keepAlive():RtspRequest {check(phase==RtspPhase.PLAYING);return request("GET_PARAMETER",origin,"Content-Length: 0\r\n")}
    fun teardown():RtspRequest {check(phase==RtspPhase.SETUP||phase==RtspPhase.PLAYING);return request("TEARDOWN",origin)}
    private fun fail():RtspOutcome {phase=RtspPhase.FAILED;pending=null;auth=null;sessionId=null;return RtspOutcome.FAILED}
    /** Headers already parsed by RtspWireReader. Body/SDP validation is a separate admission step. */
    fun accept(status:Int,sequence:Int,headers:Map<String,String>):RtspOutcome {
        if(phase==RtspPhase.CLOSED || phase==RtspPhase.FAILED)return RtspOutcome.FAILED
        val method=pending ?: return fail();pending=null
        if(sequence!=cseq)return fail()
        if(status==401 && method=="DESCRIBE" && !challenged){
            challenged=true;auth=challenge(headers["www-authenticate"] ?: "") ?: return fail();return RtspOutcome.RETRY
        }
        if(status!=200)return fail()
        when(method){
            "DESCRIBE"->{if(!headers["content-type"].equals("application/sdp",true))return fail();phase=RtspPhase.DESCRIBED}
            "SETUP"->if(!acceptSetup(headers))return fail()
            "PLAY"->{if(!matchesSession(headers["session"]))return fail();phase=RtspPhase.PLAYING}
            "GET_PARAMETER"->if(!matchesSession(headers["session"]))return fail()
            "TEARDOWN"->{if(!matchesSession(headers["session"]))return fail();close()}
            else->return fail()
        }
        return RtspOutcome.OK
    }
    private class SessionHeader(val id: String, val timeoutSeconds: Int)

    private fun parseSessionHeader(value: String): SessionHeader? {
        val match = Regex("([A-Za-z0-9._-]{1,128})(?:;timeout=([0-9]{1,4}))?").matchEntire(value) ?: return null
        val timeout = match.groupValues[2].toIntOrNull() ?: 60
        if (timeout !in 1..3600) return null
        return SessionHeader(match.groupValues[1], timeout)
    }

    // Some cameras omit Session in successful post-SETUP responses.
    private fun matchesSession(value: String?): Boolean {
        val expected = sessionId ?: return false
        return value == null || parseSessionHeader(value)?.id == expected
    }

    private fun acceptSetup(headers: Map<String, String>): Boolean {
        val session = parseSessionHeader(headers["session"] ?: return false) ?: return false
        val transport = headers["transport"] ?: return false
        val pair = "$setupChannels-${setupChannels + 1}"
        val pattern = Regex("RTP/AVP/TCP;unicast;interleaved=$pair(?:;ssrc=[0-9A-Fa-f]{8})?", RegexOption.IGNORE_CASE)
        if (!transport.matches(pattern)) return false
        if (setupChannels == 2) {
            if (sessionId != session.id) return false
            audioConfigured = true
        }
        sessionTimeoutSeconds = if (setupChannels == 0) session.timeoutSeconds else minOf(sessionTimeoutSeconds, session.timeoutSeconds)
        sessionId = session.id
        phase = RtspPhase.SETUP
        return true
    }

    override fun close(){phase=RtspPhase.CLOSED;pending=null;auth=null;sessionId=null}
}
