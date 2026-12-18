package myicsee.app.camera

import myicsee.core.LensPair
import java.net.InetAddress
import java.net.URI
import java.util.UUID

private const val CREDENTIAL_LIMIT = 128
private const val DEFAULT_RTSP_PORT = 554
private const val HOST_LIMIT = 255
private const val NAME_LIMIT = 40
private const val PORT_MAX = 65535
private const val URL_LIMIT = 512

private class OnvifSource(
    val deviceService: String = "",
    val profileToken: String = "",
    val firstSource: String = "",
    val secondSource: String = "",
    val secondEndpoint: String = "",
    val secondToken: String = "",
)

/** Numeric private-LAN endpoint; credentials are separate and never included in toString. */
internal class CameraProfile private constructor(
    @JvmField val id: String,
    @JvmField val name: String,
    @JvmField val endpoint: String,
    @JvmField val user: String,
    @JvmField val password: String,
    private val source: OnvifSource = OnvifSource(),
) {
    @JvmField val deviceService = source.deviceService

    @JvmField val profileToken = source.profileToken

    @JvmField val firstSource = source.firstSource

    @JvmField val secondSource = source.secondSource

    @JvmField val secondEndpoint = source.secondEndpoint

    @JvmField val secondToken = source.secondToken

    fun hasOnvif(): Boolean = deviceService.isNotEmpty() && profileToken.isNotEmpty()

    fun withOnvif(
        device: String?,
        token: String?,
    ): CameraProfile? =
        try {
            val invalidToken = token == null || !OnvifMediaCodec.token(token)
            if (device == null ||
                invalidToken ||
                OnvifDiscoveryCodec.endpoint(device, InetAddress.getByName(host())) == null
            ) {
                null
            } else {
                CameraProfile(id, name, endpoint, user, password, OnvifSource(device, token))
            }
        } catch (_: Exception) {
            null
        }

    fun hasSecondLens(): Boolean = secondEndpoint.isNotEmpty()

    fun withSecondLens(
        firstSource: String?,
        secondSource: String?,
        secondEndpoint: String?,
        secondToken: String?,
    ): CameraProfile? {
        if (!hasOnvif() || firstSource == null || secondSource == null) return null
        if (secondEndpoint == null || secondToken == null) return null
        if (!LensPair.eligible(profileToken, firstSource, secondToken, secondSource)) return null
        if (!text(secondEndpoint, URL_LIMIT) ||
            !validEndpoint(secondEndpoint) ||
            endpoint == secondEndpoint
        ) {
            return null
        }
        if (host() != URI.create(secondEndpoint).host) return null
        return CameraProfile(
            id,
            name,
            endpoint,
            user,
            password,
            OnvifSource(deviceService, profileToken, firstSource, secondSource, secondEndpoint, secondToken),
        )
    }

    fun secondLens(): CameraProfile? =
        if (!hasSecondLens()) {
            null
        } else {
            CameraProfile(id, name, secondEndpoint, user, password, OnvifSource(deviceService, secondToken))
        }

    fun renamed(value: String): CameraProfile? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || !text(trimmed, NAME_LIMIT)) return null
        return CameraProfile(id, trimmed, endpoint, user, password, source)
    }

    fun port(): Int = URI.create(endpoint).port.let { if (it < 0) DEFAULT_RTSP_PORT else it }

    fun host(): String = URI.create(endpoint).host

    override fun toString(): String = "CameraProfile(redacted)"

    companion object {
        const val LIMIT = 8
        private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
        private val ipv4 = Regex("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}")

        @JvmStatic fun idValid(id: String?): Boolean = id != null && idPattern.matches(id)

        @JvmStatic fun newId(): String = UUID.randomUUID().toString()

        private fun text(
            s: String,
            max: Int,
        ): Boolean = s.length <= max && !forbidden.containsMatchIn(s)

        @JvmStatic fun of(
            id: String?,
            name: String?,
            endpoint: String?,
            user: String?,
            password: String?,
        ): CameraProfile? {
            if (id == null || name == null || endpoint == null) return null
            if (user == null || password == null) return null
            if (!idValid(id) || !text(name, NAME_LIMIT)) return null
            if (!text(endpoint, URL_LIMIT) || !validEndpoint(endpoint)) return null
            if (!text(user, CREDENTIAL_LIMIT) || !text(password, CREDENTIAL_LIMIT)) return null
// Match String.trim() in the former Java implementation, not Kotlin's Unicode trim.
            val trimmed = name.trim { it <= ' ' }
            return trimmed.takeIf { it.isNotEmpty() }?.let { CameraProfile(id, it, endpoint, user, password) }
        }

        @JvmStatic fun validEndpoint(raw: String?): Boolean {
            if (raw == null) return false
            return try {
                val uri = URI(raw)
                validStream(uri)
            } catch (_: java.net.URISyntaxException) {
                false
            }
        }

        private fun validStream(uri: URI): Boolean {
            if (uri.scheme != "rtsp" || uri.rawUserInfo != null || uri.rawFragment != null) return false
            val host = uri.host ?: return false
            if (!ipv4.matches(host)) return false
            if (!privateHost(host)) return false
            val port = uri.port
            val validPort = port == -1 || port in 1..PORT_MAX
            val authority = host + if (port == -1) "" else ":$port"
            return validPort && uri.rawAuthority == authority && !uri.rawPath.isNullOrEmpty()
        }

        private fun privateHost(host: String): Boolean {
            val parts = host.split('.').map { it.toInt() }
            if (parts.any { it > HOST_LIMIT }) return false
            return ConnectLan.privateV4(InetAddress.getByAddress(parts.map { it.toByte() }.toByteArray()))
        }
    }
}
