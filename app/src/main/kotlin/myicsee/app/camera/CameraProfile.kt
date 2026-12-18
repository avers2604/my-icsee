package myicsee.app.camera

import java.net.InetAddress
import java.net.URI
import java.util.UUID
import myicsee.core.LensPair

/** Numeric private-LAN endpoint; credentials are separate and never included in toString. */
internal class CameraProfile private constructor(
    @JvmField val id: String,
    @JvmField val name: String,
    @JvmField val endpoint: String,
    @JvmField val user: String,
    @JvmField val password: String,
    @JvmField val deviceService: String = "",
    @JvmField val profileToken: String = "",
    @JvmField val firstSource: String = "",
    @JvmField val secondSource: String = "",
    @JvmField val secondEndpoint: String = "",
    @JvmField val secondToken: String = ""
) {
    fun hasOnvif(): Boolean = deviceService.isNotEmpty() && profileToken.isNotEmpty()

    fun withOnvif(device: String?, token: String?): CameraProfile? = try {
        if (device == null || token == null || !OnvifMediaCodec.token(token) ||
            OnvifDiscoveryCodec.endpoint(device, InetAddress.getByName(host())) == null) null
        else CameraProfile(id, name, endpoint, user, password, device, token)
    } catch (_: Exception) { null }

    fun hasSecondLens(): Boolean = secondEndpoint.isNotEmpty()

    fun withSecondLens(firstSource: String?, secondSource: String?, secondEndpoint: String?, secondToken: String?): CameraProfile? {
        if (!hasOnvif() || firstSource == null || secondSource == null || secondEndpoint == null || secondToken == null ||
            !LensPair.eligible(profileToken, firstSource, secondToken, secondSource) ||
            !text(secondEndpoint, 512) || !validEndpoint(secondEndpoint) || endpoint == secondEndpoint) return null
        if (host() != URI.create(secondEndpoint).host) return null
        return CameraProfile(id, name, endpoint, user, password, deviceService, profileToken,
            firstSource, secondSource, secondEndpoint, secondToken)
    }

    fun secondLens(): CameraProfile? = if (!hasSecondLens()) null else
        CameraProfile(id, name, secondEndpoint, user, password, deviceService, secondToken)

    fun renamed(value: String): CameraProfile? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || !text(trimmed, 40)) return null
        return CameraProfile(id, trimmed, endpoint, user, password, deviceService, profileToken,
            firstSource, secondSource, secondEndpoint, secondToken)
    }

    fun port(): Int = URI.create(endpoint).port.let { if (it < 0) 554 else it }
    fun host(): String = URI.create(endpoint).host
    override fun toString(): String = "CameraProfile(redacted)"

    companion object {
        const val LIMIT = 8
        private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
        private val ipv4 = Regex("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}")

        @JvmStatic fun idValid(id: String?): Boolean = id != null && idPattern.matches(id)
        @JvmStatic fun newId(): String = UUID.randomUUID().toString()
        private fun text(s: String, max: Int): Boolean = s.length <= max && !forbidden.containsMatchIn(s)

        @JvmStatic fun of(id: String?, name: String?, endpoint: String?, user: String?, password: String?): CameraProfile? {
            if (id == null || name == null || endpoint == null || user == null || password == null ||
                !idValid(id) || !text(name, 40) || !text(endpoint, 512) || !text(user, 128) ||
                !text(password, 128) || !validEndpoint(endpoint)) return null
            // Match String.trim() in the former Java implementation, not Kotlin's Unicode trim.
            val trimmed = name.trim { it <= ' ' }
            if (trimmed.isEmpty()) return null
            return CameraProfile(id, trimmed, endpoint, user, password)
        }

        @JvmStatic fun validEndpoint(raw: String?): Boolean {
            if (raw == null) return false
            return try {
                val uri = URI(raw)
                if (uri.scheme != "rtsp" || uri.rawUserInfo != null || uri.rawFragment != null) return false
                val host = uri.host ?: return false
                if (!ipv4.matches(host)) return false
                val parts = host.split('.').map { it.toInt() }
                if (parts.any { it > 255 }) return false
                if (!ConnectLan.privateV4(InetAddress.getByAddress(parts.map { it.toByte() }.toByteArray()))) return false
                val port = uri.port
                if (port != -1 && port !in 1..65535) return false
                if (uri.rawAuthority != host + (if (port == -1) "" else ":$port")) return false
                !uri.rawPath.isNullOrEmpty()
            } catch (_: Exception) { false }
        }
    }
}
