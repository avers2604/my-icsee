package myicsee.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

private const val ASCII_SPACE = 32
private const val BYTE_MASK = 255
private const val DEFAULT_TIMEOUT_S = 60
private const val FIRST_VISIBLE = 33
private const val HEADER_LIMIT = 1024
private const val LAST_VISIBLE = 126
private const val MAX_TIMEOUT_S = 3600
private const val NONCE_BYTES = 16
private const val OK = 200
private const val PASSWORD_LIMIT = 256
private const val SEPARATOR_GROUP = 4
private const val TOKEN_GROUP = 3
private const val UNAUTHORIZED = 401
private const val USER_LIMIT = 128

enum class RtspPhase { NEW, DESCRIBED, SETUP, PLAYING, CLOSED, FAILED }

enum class RtspOutcome { OK, RETRY, FAILED }

class RtspRequest internal constructor(
    private val wire: String,
) {
    fun bytes() = wire.toByteArray(Charsets.US_ASCII)

    override fun toString() = "RtspRequest(redacted)"
}

/** Video and optional audio track, one outstanding request; caller owns a bound socket and all deadlines. */
class RtspSession(
    origin: String,
    private val user: String,
    private val password: String,
    private val allowBasic: Boolean = false,
    private val nonceSource: () -> String = {
        ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }.joinToString("") {
            "%02x".format(
                it.toInt() and BYTE_MASK,
            )
        }
    },
) : AutoCloseable {
    private val root = requireNotNull(RtspEndpoint.parse(origin))
    private val origin = root.toASCIIString()
    var phase = RtspPhase.NEW
        private set
    private var cseq = 0
    private var pending: String? = null
    private var sessionId: String? = null
    var sessionTimeoutSeconds = DEFAULT_TIMEOUT_S
        private set
    private var setupChannels = 0
    private var audioConfigured = false
    private var challenged = false
    private var auth: Auth? = null
    private var count = 0

    init {
        require(
            user.length <= USER_LIMIT &&
                password.length <= PASSWORD_LIMIT &&
                user.all { it.code in FIRST_VISIBLE..LAST_VISIBLE && it !in ":\"\\" } &&
                password.all { it.code in ASCII_SPACE..LAST_VISIBLE } &&
                (user.isNotEmpty() || password.isEmpty()),
        )
    }

    private class Auth(
        val scheme: String,
        val realm: String,
        val nonce: String = "",
        val algorithm: String = "MD5",
        val qop: Boolean = false,
        val opaque: String? = null,
    )

    private object Challenges {
        fun parse(
            value: String,
            user: String,
            allowBasic: Boolean,
        ): Auth? {
            if (value.length > HEADER_LIMIT ||
                value.any { it.code !in ASCII_SPACE..LAST_VISIBLE } ||
                user.isEmpty()
            ) {
                return null
            }
            val scheme = value.substringBefore(' ')
            val rest = value.substringAfter(' ', "")
            return parameters(rest)?.let { challenge(scheme, it, allowBasic) }
        }

        private fun challenge(
            scheme: String,
            fields: Map<String, String>,
            allowBasic: Boolean,
        ): Auth? {
            val realm = fields["realm"]?.takeIf { it.isNotEmpty() } ?: return null
            return if (scheme.equals("Basic", true)) {
                if (allowBasic && fields.keys == setOf("realm")) Auth("Basic", realm) else null
            } else {
                digest(scheme, fields, realm)
            }
        }

        private fun parameters(rest: String): Map<String, String>? {
            val fields = linkedMapOf<String, String>()
            val pattern = Regex("""\s*([A-Za-z][A-Za-z0-9-]*)\s*=\s*(?:"([ !#-\[\]-~]*)"|([A-Za-z0-9._-]+))\s*(,|$)""")
            var offset = 0
            while (offset < rest.length) {
                val match = pattern.find(rest, offset)?.takeIf { it.range.first == offset }
                if (match == null || !add(fields, match, rest.length)) return null
                offset = match.range.last + 1
            }
            return fields
        }

        private fun add(
            fields: MutableMap<String, String>,
            m: MatchResult,
            length: Int,
        ): Boolean {
            val key = m.groupValues[1].lowercase(Locale.ROOT)
            if (fields.put(key, m.groups[2]?.value ?: m.groupValues[TOKEN_GROUP]) != null) return false
            return m.groupValues[SEPARATOR_GROUP] != "," || m.range.last + 1 != length
        }

        private fun digest(
            scheme: String,
            fields: Map<String, String>,
            realm: String,
        ): Auth? {
            if (!scheme.equals("Digest", true) ||
                fields.keys.any { it !in setOf("realm", "nonce", "algorithm", "qop", "opaque") }
            ) {
                return null
            }
            val nonce = fields["nonce"]?.takeIf { it.isNotEmpty() } ?: return null
            val algorithm = (fields["algorithm"] ?: "MD5").uppercase(Locale.ROOT)
            if (algorithm !in setOf("MD5", "SHA-256") || fields["qop"]?.let { it != "auth" } == true) return null
            return Auth("Digest", realm, nonce, algorithm, fields.containsKey("qop"), fields["opaque"])
        }
    }

    private inner class Credentials {
        fun authorization(
            method: String,
            url: String,
        ): String? {
            val a = auth ?: return null
            if (a.scheme ==
                "Basic"
            ) {
                return "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.US_ASCII))
            }

            fun hash(s: String) =
                MessageDigest.getInstance(a.algorithm).digest(s.toByteArray(Charsets.US_ASCII)).joinToString("") {
                    "%02x".format(
                        it.toInt() and BYTE_MASK,
                    )
                }
            val ha1 = hash("$user:${a.realm}:$password")
            val ha2 = hash("$method:$url")
            val nc = String.format(Locale.ROOT, "%08x", ++count)
            val cn = if (a.qop)nonceSource().also { require(it.matches(Regex("[0-9a-f]{16,64}"))) } else ""
            val response = hash(if (a.qop) "$ha1:${a.nonce}:$nc:$cn:auth:$ha2" else "$ha1:${a.nonce}:$ha2")
            return "Digest username=\"$user\", realm=\"${a.realm}\", nonce=\"${a.nonce}\", " +
                "uri=\"$url\", response=\"$response\", algorithm=${a.algorithm}" +
                (if (a.qop) ", qop=auth, nc=$nc, cnonce=\"$cn\"" else "") + (a.opaque?.let { ", opaque=\"$it\"" } ?: "")
        }
    }

    private val credentials = Credentials()

    private fun request(
        method: String,
        url: String,
        extra: String = "",
    ): RtspRequest {
        check(pending == null && phase !in setOf(RtspPhase.CLOSED, RtspPhase.FAILED))
        val header = credentials.authorization(method, url)
        val next = ++cseq
        pending = method
        return RtspRequest(
            "$method $url RTSP/1.0\r\nCSeq: $next\r\n" + extra +
                (sessionId?.let { "Session: $it\r\n" } ?: "") + (header?.let { "Authorization: $it\r\n" } ?: "") +
                "\r\n",
        )
    }

    fun describe(): RtspRequest {
        check(phase == RtspPhase.NEW)
        return request("DESCRIBE", origin, "Accept: application/sdp\r\n")
    }

    fun setup(track: String): RtspRequest {
        check(phase == RtspPhase.DESCRIBED)
        val u = requireNotNull(RtspEndpoint.parse(track))
        require(RtspEndpoint.samePeer(u, root))
        return request("SETUP", u.toASCIIString(), "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n")
    }

    fun setupAudio(track: String): RtspRequest {
        check(phase == RtspPhase.SETUP && !audioConfigured)
        val u = requireNotNull(RtspEndpoint.parse(track))
        require(RtspEndpoint.samePeer(u, root))
        val next = request("SETUP", u.toASCIIString(), "Transport: RTP/AVP/TCP;unicast;interleaved=2-3\r\n")
        setupChannels = 2
        return next
    }

    fun play(): RtspRequest {
        check(phase == RtspPhase.SETUP)
        return request("PLAY", origin)
    }

    fun keepAlive(): RtspRequest {
        check(phase == RtspPhase.PLAYING)
        return request("GET_PARAMETER", origin, "Content-Length: 0\r\n")
    }

    fun teardown(): RtspRequest {
        check(phase == RtspPhase.SETUP || phase == RtspPhase.PLAYING)
        return request("TEARDOWN", origin)
    }

    private fun fail(): RtspOutcome {
        phase = RtspPhase.FAILED
        pending = null
        auth = null
        sessionId = null
        return RtspOutcome.FAILED
    }

    /** Headers already parsed by RtspWireReader. Body/SDP validation is a separate admission step. */
    fun accept(
        status: Int,
        sequence: Int,
        headers: Map<String, String>,
    ): RtspOutcome {
        if (phase == RtspPhase.CLOSED || phase == RtspPhase.FAILED) return RtspOutcome.FAILED
        val method = pending ?: return fail()
        pending = null
        return when {
            sequence != cseq -> fail()
            status == UNAUTHORIZED && method == "DESCRIBE" && !challenged -> reply.retry(headers)
            status != OK || !reply.success(method, headers) -> fail()
            else -> RtspOutcome.OK
        }
    }

    private val reply = Reply()

    private class SessionHeader(
        val id: String,
        val timeoutSeconds: Int,
    )

    private inner class Reply {
        fun retry(headers: Map<String, String>): RtspOutcome {
            challenged = true
            auth = Challenges.parse(headers["www-authenticate"].orEmpty(), user, allowBasic)
            return if (auth == null) fail() else RtspOutcome.RETRY
        }

        fun success(
            method: String,
            headers: Map<String, String>,
        ): Boolean =
            when (method) {
                "DESCRIBE" ->
                    headers["content-type"].equals("application/sdp", true).also {
                        if (it) {
                            phase =
                                RtspPhase.DESCRIBED
                        }
                    }
                "SETUP" -> acceptSetup(headers)
                "PLAY" -> matchesSession(headers["session"]).also { if (it)phase = RtspPhase.PLAYING }
                "GET_PARAMETER" -> matchesSession(headers["session"])
                "TEARDOWN" -> matchesSession(headers["session"]).also { if (it)close() }
                else -> false
            }

        private fun parseSessionHeader(value: String): SessionHeader? {
            val match = Regex("([A-Za-z0-9._-]{1,128})(?:;timeout=([0-9]{1,4}))?").matchEntire(value) ?: return null
            val timeout = match.groupValues[2].toIntOrNull() ?: DEFAULT_TIMEOUT_S
            if (timeout !in 1..MAX_TIMEOUT_S) return null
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
            val pattern =
                Regex("RTP/AVP/TCP;unicast;interleaved=$pair(?:;ssrc=[0-9A-Fa-f]{8})?", RegexOption.IGNORE_CASE)
            val audio = setupChannels == 2
            if (!transport.matches(pattern) || audio && sessionId != session.id) return false
            if (audio) audioConfigured = true
            sessionTimeoutSeconds =
                if (setupChannels == 0) session.timeoutSeconds else minOf(sessionTimeoutSeconds, session.timeoutSeconds)
            sessionId = session.id
            phase = RtspPhase.SETUP
            return true
        }
    }

    override fun close() {
        phase = RtspPhase.CLOSED
        pending = null
        auth = null
        sessionId = null
    }
}
