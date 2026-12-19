package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.Operation
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.app.camera.OnvifMediaCodec.Profile
import myicsee.app.camera.OnvifMediaCodec.Step
import myicsee.core.SnapshotPolicy
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val CONNECT_MS = 3000
private const val READ_MS = 4500
private const val TOTAL_MS = 7000L
private const val SHORT_PULSE_MS = 240
private const val SECOND_MS = 1000
private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
private const val CLOSE_HEADERS = "Connection: close\r\nAccept-Encoding: identity\r\n\r\n"

/** Map protocol errors to a local message without ever forwarding server text to the UI. */
@Suppress("TooGenericExceptionCaught")
private inline fun <T> describe(
    @StringRes fallback: Int,
    block: () -> T,
): T =
    try {
        block()
    } catch (failure: Exception) {
        throw OnvifFailure.describe(failure, fallback)
    }

/** One selected camera and one PTZ session. Keep all existing Java call sites and test seams. */
@Suppress("TooManyFunctions", "LongParameterList")
internal class OnvifMediaClient
    @JvmOverloads
    constructor(
        context: Context,
        selected: OnvifDiscovery.Result,
        private val user: String,
        private val password: String,
        expectedNetwork: Network? = null,
        private val tcp: Tcp = Tcp { ctx, network, peer -> CameraReachability.socket(ctx, network, peer) },
    ) : AutoCloseable {
        fun interface Tcp {
            @Throws(IOException::class)
            fun open(
                context: Context,
                expected: Network,
                peer: InetAddress,
            ): Socket
        }

        private val context = context.applicationContext
        private val host = selected.host
        private val device = selected.deviceService
        private val peer = ConnectLan.parsePrivateV4(host) ?: throw IOException("Invalid camera")
        private val transport: OnvifConnection

        @JvmField var media: String? = null
        private var ptz: String? = null
        private var profileToken: String? = null
        private var options: ByteArray? = null
        private var defaultVelocity = false
        private var presets = emptyList<Preset>()
        private var holdArmed = false
        private var holdInFlight = false

        @Volatile private var closed = false

        @Volatile private var manualPtz = false

        @Volatile private var timedOutProfile: String? = null

        @Volatile private var pulse: PtzPulse? = null

        @Volatile private var pulseCancelled = false

        init {
            if (!OnvifMediaCodec.credential(user) ||
                !OnvifMediaCodec.credential(password)
            ) {
                throw IOException("Invalid camera")
            }
            if (user.isEmpty() && password.isNotEmpty()) throw IOException("Invalid camera")
            if (OnvifDiscoveryCodec.endpoint(device, peer) == null) throw IOException("Invalid camera")
            val lan = CameraLan.available(context, peer)
            if (expectedNetwork != null &&
                expectedNetwork != lan.network
            ) {
                throw DiscoveryFailure(R.string.discovery_changed)
            }
            transport = OnvifConnection(this.context, peer, lan, tcp)
        }

        private fun service(motor: Boolean): String =
            describe(if (motor) R.string.ptz_service_error else R.string.onvif_media) {
                val endpoint =
                    try {
                        if (motor) {
                            OnvifMediaCodec.ptzEndpoint(call(device, Operation.PTZ_CAPABILITIES), host)
                        } else {
                            OnvifMediaCodec.mediaEndpoint(call(device, Operation.CAPABILITIES), host)
                        }
                    } catch (_: OnvifFailure.Unsupported) {
                        // A missing operation or an absent service can trigger a read-only alternative.
                        val type = if (motor) OnvifMediaCodec.PTZ else OnvifMediaCodec.MEDIA
                        OnvifMediaCodec.serviceEndpoint(call(device, Operation.SERVICES), host, type)
                    }
                if (URI.create(device).scheme == "https" && URI.create(endpoint).scheme != "https") {
                    throw OnvifFailure(R.string.onvif_tls)
                }
                endpoint
            }

        @Throws(Exception::class)
        fun profiles(): List<Profile> {
            val endpoint = service(false)
            media = endpoint
            return describe(R.string.onvif_profiles) { OnvifMediaCodec.profiles(call(endpoint, Operation.PROFILES)) }
        }

        @Throws(Exception::class)
        fun stream(profile: Profile?): String {
            val endpoint = media ?: throw IOException("No profile")
            if (profile == null) throw IOException("No profile")
            return describe(R.string.onvif_stream) {
                OnvifMediaCodec.stream(call(endpoint, Operation.STREAM, profile.token), host)
            }
        }

        @Throws(Exception::class)
        fun snapshotJpeg(token: String): ByteArray {
            if (!OnvifMediaCodec.token(token)) throw IOException("Invalid profile")
            val endpoint = service(false)
            media = endpoint
            val uri = URI.create(OnvifMediaCodec.snapshot(call(endpoint, Operation.SNAPSHOT, token), endpoint))
            val data =
                transport.exchange(uri) { socket, port ->
                    val path = uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
                    val request = "GET $path HTTP/1.1\r\nHost: $host:$port\r\nAccept: image/jpeg\r\n$CLOSE_HEADERS"
                    socket.getOutputStream().apply {
                        write(request.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                    OnvifHttpResponse.jpeg(socket.getInputStream())
                }
            if (!SnapshotPolicy.jpeg(data)) throw IOException("JPEG rejected")
            return data
        }

        private fun resetPtz() {
            ptz = null
            profileToken = null
            defaultVelocity = false
            options = null
            manualPtz = false
            timedOutProfile = null
            presets = emptyList()
        }

        /** Fetch only the PTZ service. Never test motion or guess another lens during preparation. */
        @Throws(Exception::class)
        fun prepareLivePtz(token: String) {
            resetPtz()
            if (!OnvifMediaCodec.token(token)) throw IOException("Invalid profile")
            try {
                ptz = service(true)
            } catch (failure: OnvifFailure) {
                if (failure.messageRes == R.string.onvif_timeout &&
                    OnvifMediaCodec.manualPtzEndpoint(device, peer) != null
                ) {
                    timedOutProfile = token
                }
                throw failure
            }
            profileToken = token
            manualPtz = true
        }

        fun manualPtz() = manualPtz

        fun canTryManualPtz() = !closed && timedOutProfile != null

        /** Explicit opt-in for the same profile after a timeout. No traffic until the user presses a direction. */
        @Throws(IOException::class)
        fun prepareManualPtz(token: String) {
            if (closed || timedOutProfile != token) throw OnvifFailure.Unsupported()
            resetPtz()
            ptz = OnvifMediaCodec.manualPtzEndpoint(device, peer) ?: throw OnvifFailure.Unsupported()
            profileToken = token
            manualPtz = true
        }

        @Throws(Exception::class)
        fun preparePtz(token: String) {
            resetPtz()
            if (!OnvifMediaCodec.token(token)) throw IOException("Invalid profile")
            val selected =
                OnvifMediaCodec.controlProfile(profiles(), token)
                    ?: throw OnvifFailure(R.string.ptz_missing_config)
            val endpoint = service(true)
            ptz = endpoint
            profileToken = selected.token
            defaultVelocity = selected.defaultVelocity
            options =
                describe(R.string.ptz_options_error) {
                    try {
                        call(endpoint, Operation.OPTIONS, selected.ptzConfig).also(OnvifMediaCodec::validateOptions)
                    } catch (_: OnvifFailure.Unsupported) {
                        null
                    }
                }
            presets = loadPresets(endpoint)
        }

        private fun loadPresets(endpoint: String): List<Preset> =
            try {
                OnvifMediaCodec.presets(call(endpoint, Operation.PRESETS, profileToken))
            } catch (changed: DiscoveryFailure) {
                throw changed
            } catch (denied: CameraAccessDenied) {
                if (Step.entries.none(::supports)) throw denied
                emptyList()
            } catch (_: Exception) {
                emptyList()
            }

        fun supports(step: Step): Boolean =
            try {
                val limits = options
                when {
                    step != Step.PULSE -> limits != null && OnvifMediaCodec.relativeSupported(limits, step)
                    limits == null -> defaultVelocity || manualPtz
                    else -> OnvifMediaCodec.holdSupported(limits) || OnvifMediaCodec.pulseSupported(limits)
                }
            } catch (_: Exception) {
                false
            }

        fun presets(): List<Preset> = ArrayList(presets)

        @Throws(Exception::class)
        fun move(
            direction: Direction,
            step: Step,
        ) {
            val endpoint = ptz ?: throw IOException("Movement unsupported")
            if (profileToken == null || !supports(step)) throw IOException("Movement unsupported")
            if (step != Step.PULSE) {
                val reply = call(endpoint, Operation.RELATIVE, profileToken, direction = direction, step = step)
                OnvifMediaCodec.acknowledged(reply, Operation.RELATIVE)
                return
            }
            val limits = options
            if (limits != null && !OnvifMediaCodec.pulseSupported(limits)) throw OnvifFailure.Unsupported()
            continuous(direction, Operation.PULSE, SHORT_PULSE_MS)
        }

        /** Arm on touch down, never on a worker that may not run until after release. */
        @Synchronized
        fun armHold() {
            if (closed || holdInFlight || pulse != null) return
            pulseCancelled = false
            holdArmed = true
        }

        fun endHold() = endPulse()

        private class CancelledHold : IOException()

        @Throws(Exception::class)
        fun hold(direction: Direction?) {
            synchronized(this) {
                val cancelled = closed || pulseCancelled
                if (cancelled || !holdArmed || holdInFlight) return
                holdArmed = false
                holdInFlight = true
            }
            try {
                if (ptz == null || profileToken == null || direction == null) throw IOException("PTZ unavailable")
                moveWhileHeld(direction)
                // Both the move and the independent Stop were acknowledged.
                defaultVelocity = true
                manualPtz = false
            } catch (_: CancelledHold) {
                // Finger lifted during connection. Nothing was sent.
            } finally {
                synchronized(this) { holdInFlight = false }
            }
        }

        private fun moveWhileHeld(direction: Direction) {
            val limits = options
            if (limits != null && !OnvifMediaCodec.holdSupported(limits)) {
                if (!OnvifMediaCodec.pulseSupported(limits)) throw OnvifFailure.Unsupported()
                continuous(direction, Operation.PULSE, SECOND_MS)
            } else {
                if (limits == null && !defaultVelocity && !manualPtz) throw OnvifFailure.Unsupported()
                continuous(direction, Operation.HOLD, PtzPulse.HOLD_SECONDS * SECOND_MS)
            }
        }

        private fun independentStop(
            endpoint: String,
            token: String,
        ) {
            val target = OnvifDiscovery.Result(host, device)
            OnvifMediaClient(context, target, user, password, transport.network, tcp).use { halt ->
                if (transport.handle != halt.transport.handle) throw DiscoveryFailure(R.string.discovery_changed)
                halt.ptz = endpoint
                halt.profileToken = token
                halt.stop()
            }
        }

        private fun continuous(
            direction: Direction,
            op: Operation,
            limitMillis: Int,
        ) {
            val endpoint = ptz ?: throw IOException("PTZ unavailable")
            val token = profileToken ?: throw IOException("PTZ unavailable")
            val guard = PtzPulse({ independentStop(endpoint, token) }, limitMillis)
            synchronized(this) {
                if (pulse != null) throw IOException("Movement already active")
                pulse = guard
            }
            try {
                guard.dispatch {
                    val reply = call(endpoint, op, token, direction = direction, step = Step.PULSE)
                    OnvifMediaCodec.acknowledged(reply, op)
                }
            } finally {
                try {
                    guard.await()
                } finally {
                    pulse = null
                }
            }
        }

        // Any failure other than a confirmed denial could follow an executed movement.
        @Suppress("TooGenericExceptionCaught")
        private inline fun PtzPulse.dispatch(block: () -> Unit) {
            try {
                block()
            } catch (rejected: CameraAccessDenied) {
                denied()
                throw rejected
            } catch (failure: Exception) {
                cancelWait()
                throw failure
            }
        }

        @Synchronized
        fun armPulse() {
            if (!closed && !holdInFlight && pulse == null) pulseCancelled = false
        }

        @Synchronized
        fun endPulse() {
            holdArmed = false
            pulseCancelled = true
            pulse?.cancelWait()
        }

        @Throws(Exception::class)
        fun gotoPreset(selected: Preset) {
            val endpoint = ptz ?: throw IOException("Preset unavailable")
            if (profileToken == null || selected !in presets) throw IOException("Preset unavailable")
            val reply = call(endpoint, Operation.GOTO, profileToken, preset = selected.token)
            OnvifMediaCodec.acknowledged(reply, Operation.GOTO)
        }

        @Throws(Exception::class)
        fun stop() {
            val endpoint = ptz ?: throw IOException("PTZ unavailable")
            if (profileToken == null) throw IOException("PTZ unavailable")
            OnvifMediaCodec.acknowledged(call(endpoint, Operation.STOP, profileToken), Operation.STOP)
        }

        private fun call(
            endpoint: String,
            op: Operation,
            token: String? = null,
            preset: String? = null,
            direction: Direction? = null,
            step: Step? = null,
        ): ByteArray {
            transport.checkLan()
            if (OnvifDiscoveryCodec.endpoint(endpoint, peer) == null) throw IOException("Network or endpoint denied")
            val uri = URI.create(endpoint)
            val body = OnvifMediaCodec.request(op, token, user, password, preset, direction, step)
            return transport.exchange(uri) { connection, port ->
                val output = connection.getOutputStream()
                val action = OnvifMediaCodec.action(op)
                val header =
                    "POST ${uri.rawPath} HTTP/1.1\r\nHost: $host:$port\r\n" +
                        "Content-Type: application/soap+xml; charset=utf-8; action=\"$action\"\r\n" +
                        "SOAPAction: \"$action\"\r\nContent-Length: ${body.size}\r\n$CLOSE_HEADERS"
                // Small embedded servers may expect a complete request in one write.
                val packet = header.toByteArray(Charsets.US_ASCII) + body
                if (op.continuous() && pulseCancelled) throw CancelledHold()
                try {
                    output.write(packet)
                    output.flush()
                } finally {
                    if (op.continuous()) pulse?.sent()
                }
                OnvifHttpResponse.read(connection.getInputStream())
            }
        }

        @Synchronized
        override fun close() {
            closed = true
            endPulse()
            transport.close()
        }
    }

/** Direct LAN only. Validate the selected transport before and after each exchange. */
private class OnvifConnection(
    private val context: Context,
    private val peer: InetAddress,
    lan: CameraLan,
    private val tcp: OnvifMediaClient.Tcp,
) : AutoCloseable {
    val network: Network = lan.network
    val handle = lan.handle()
    private val main = Handler(Looper.getMainLooper())
    private var socket: Socket? = null

    @Volatile private var closed = false

    fun checkLan() {
        if (closed || CameraLan.available(context, peer).handle() != handle) {
            throw DiscoveryFailure(R.string.discovery_changed)
        }
    }

    @Synchronized
    private fun own(next: Socket) {
        if (closed) {
            next.close()
            throw IOException("Closed")
        }
        socket = next
    }

    @Synchronized
    private fun discard(old: Socket) {
        try {
            old.close()
        } catch (_: IOException) {
            // A timeout and cancellation can close the same socket.
        }
        if (socket === old) socket = null
    }

    fun exchange(
        uri: URI,
        block: (Socket, Int) -> ByteArray,
    ): ByteArray {
        checkLan()
        val tls = uri.scheme == "https"
        val port =
            if (uri.port != -1) {
                uri.port
            } else if (tls) {
                HTTPS_PORT
            } else {
                HTTP_PORT
            }
        val raw = describe(R.string.onvif_connect) { tcp.open(context, network, peer).also(::own) }
        val timeout = Runnable { discard(raw) }
        main.postDelayed(timeout, TOTAL_MS)
        try {
            describe(R.string.onvif_connect) {
                CameraReachability.connect(context, network, raw, peer, port, CONNECT_MS)
                raw.soTimeout = READ_MS
            }
            val connection = if (tls) secure(raw, uri.host, port) else raw
            checkLan()
            val result = block(connection, port)
            checkLan()
            return result
        } finally {
            main.removeCallbacks(timeout)
            discard(raw)
        }
    }

    private fun secure(
        raw: Socket,
        host: String,
        port: Int,
    ): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val secure = factory.createSocket(raw, host, port, true) as SSLSocket
        secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        secure.startHandshake()
        return secure
    }

    @Synchronized
    override fun close() {
        closed = true
        socket?.let(::discard)
    }
}
