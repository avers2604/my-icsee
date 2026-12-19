package myicsee.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import myicsee.app.R
import myicsee.app.camera.DvripLightingClient.AlarmListener
import myicsee.app.camera.DvripLightingClient.ArchiveConsumer
import myicsee.app.camera.DvripLightingClient.Change
import myicsee.app.camera.DvripLightingClient.DiagnosticGroup
import myicsee.app.camera.DvripLightingClient.PlaybackEnd
import myicsee.app.camera.DvripLightingClient.SirenResult
import myicsee.app.camera.DvripLightingWire.Frame
import myicsee.app.camera.DvripLightingWire.Section
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.core.AlarmWire
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchivePlaybackWire
import myicsee.core.ChannelPolicy
import myicsee.core.DvripAttemptGuard
import myicsee.core.TalkDrain
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.LocalDateTime

private const val PORT = 34567
private const val CONNECT_MS = 2500
private const val DEFAULT_MS = 12_000L
private const val PLAYBACK_MS = 75_000L
private const val ALARM_MARGIN_MS = 15_000L
private const val TALK_MS = 18_000L
private const val HOLD_MARGIN_MS = 7_000L
private const val ACK = 100
private const val LAST_CHANNEL = 63
private const val SHORT_OBSERVATION = 30
private const val MEDIUM_OBSERVATION = 120
private const val LONG_OBSERVATION = 300
private const val SECOND_MS = 1_000L
private const val TALK_LIMIT_MS = 8_000L
private const val BLOCK_MS = 40L

/** One explicit command or bounded stream per client. All modes share the same per-host login gate. */
@Suppress("TooManyFunctions") // Keep the existing typed entry points, never expose a generic command interface.
internal class DvripLightingClient
    @JvmOverloads
    constructor(
        context: Context,
        private val camera: CameraProfile,
        private val compatibilityMode: Boolean = false,
    ) : AutoCloseable {
        private val context = context.applicationContext
        private val main = Handler(Looper.getMainLooper())

        @Volatile private var closed = false

        @Volatile private var capture: DvripTalkCapture? = null
        private var socket: Socket? = null
        private var remember = false

        companion object {
            private val guard = DvripAttemptGuard(SystemClock::elapsedRealtime)

            @JvmStatic fun loginStatus(host: String) = guard.status(host)
        }

        class LoginDenied(
            @JvmField val code: Int,
        ) : IOException("DVRIP login denied")

        class Cooldown : IOException("DVRIP retry cooldown")

        class ChannelUnavailable : IOException("Unconfirmed archive channel")

        enum class Change { VERIFIED, NOT_SENT, UNCERTAIN }

        enum class SirenResult { ACKNOWLEDGED, NOT_SENT, UNCERTAIN }

        enum class PlaybackEnd { NATURAL_END, LIMIT, CONSUMER_STOP }

        enum class DiagnosticGroup(
            val section: Section? = null,
        ) {
            SYSTEM,
            STORAGE,
            RECORD(Section.RECORD),
            IMAGE(Section.IMAGE),
            SPEAKER(Section.SPEAKER),
            MIC(Section.MIC),
            MIC_ALT(Section.MIC_ALT),
            MOTION_TIMING(Section.MOTION),
            WHITE_LIGHT(Section.WHITE),
        }

        fun interface ArchiveConsumer {
            @Throws(Exception::class)
            fun accept(payload: ByteArray): Boolean
        }

        interface AlarmListener {
            fun ready()

            fun event(
                channel: Int?,
                code: String?,
                status: String,
            )
        }

        fun interface TalkListener {
            fun recording()
        }

        fun rememberOnSuccess(enabled: Boolean) {
            remember = enabled
        }

        @Synchronized private fun own(next: Socket) {
            if (closed) {
                next.close()
                throw IOException("Closed")
            }
            socket = next
        }

        private fun checkNetwork(network: Network) {
            if (closed || network != CameraReachability.network(context, camera)) throw IOException("LAN unavailable")
        }

        private class Mode(
            val limit: Long = DEFAULT_MS,
            val ptz: XmPtzSession? = null,
            val talk: Boolean = false,
        )

        private fun connect(
            mode: Mode,
            deadline: Runnable,
        ): Connection {
            val network = CameraReachability.network(context, camera) ?: throw IOException("No LAN")
            val peer = ConnectLan.parsePrivateV4(camera.host()) ?: throw IOException("Invalid DVRIP address")
            val current = CameraReachability.socket(context, network, peer)
            own(current)
            if (!main.postDelayed(deadline, mode.limit)) throw IOException("Session deadline unavailable")
            checkNetwork(network)
            CameraReachability.connect(context, network, current, peer, PORT, CONNECT_MS)
            if (mode.ptz != null) {
                if (mode.ptz.closed()) throw IOException("PTZ cancelled")
                current.tcpNoDelay = true
            }
            current.soTimeout = CONNECT_MS
            checkNetwork(network)
            return Connection(current) { checkNetwork(network) }
        }

        // Login keeps its normal deadline. Leave time for the final hold and both replies.
        private fun extendPtzDeadline(deadline: Runnable) {
            main.removeCallbacks(deadline)
            val limit = XmPtzSession.MAX_SESSION_MS + DEFAULT_MS
            if (!main.postDelayed(deadline, limit)) throw IOException("Session deadline unavailable")
        }

        private fun validateCredentials(
            username: String,
            password: String,
        ) {
            if (!ControlFields.valid(username, password)) throw IOException("Invalid credentials")
        }

        private fun <T> session(
            username: String,
            password: String,
            mode: Mode = Mode(),
            task: Connection.() -> T,
        ): T {
            val host = camera.host()
            if (!guard.begin(host)) throw Cooldown()
            var outcome: Int? = null
            val deadline = Runnable(::close)
            try {
                validateCredentials(username, password)
                val current = connect(mode, deadline)
                try {
                    current.login(username, password, compatibilityMode || mode.talk)
                    outcome = ACK
                } catch (denied: LoginDenied) {
                    outcome = denied.code
                    throw denied
                }
                if (compatibilityMode) current.negotiate()
                if (mode.ptz != null) extendPtzDeadline(deadline)
                val result = current.task()
                if (remember && !closed && !CameraVault.rememberControls(context, camera, username, password)) {
                    main.post { Toast.makeText(context, R.string.save_error, Toast.LENGTH_SHORT).show() }
                }
                return result
            } finally {
                try {
                    main.removeCallbacks(deadline)
                    close()
                } finally {
                    guard.finish(host, outcome)
                }
            }
        }

        @Throws(Exception::class)
        fun inspect(
            username: String,
            password: String,
        ): DvripLightingStatus =
            session(username, password) {
                val params = DvripLightingStatus.channel(readConfig(1, Section.PARAMETERS))
                val extended = DvripLightingStatus.channel(readConfig(2, Section.EXTENDED))
                checkNetwork()
                DvripLightingStatus.from(params, extended)
            }

        @Throws(Exception::class)
        fun setWhite(
            username: String,
            password: String,
            expected: String?,
            target: String?,
        ): Change {
            if (target == null || target != DvripWhiteLight.opposite(expected)) return Change.NOT_SENT
            return session(username, password) {
                val fresh = readConfig(1, Section.EXTENDED)
                if (expected != DvripWhiteLight.mode(fresh)) return@session Change.NOT_SENT
                val packet = DvripLightingWire.encodeWhiteWrite(sid, fresh, expected, target)
                writeAndVerify(packet, 2, Section.EXTENDED) { target == DvripWhiteLight.mode(it) }
            }
        }

        @Throws(Exception::class)
        fun personTracking(
            user: String,
            password: String,
            expected: PersonTracking.State?,
            action: PersonTracking.Action,
        ) = session(user, password) { PersonTracking.run(this, expected, action) }

        @Throws(Exception::class)
        fun inspectSmart(
            username: String,
            password: String,
        ): DvripSmartStatus = session(username, password) { smartStatus() }

        @Throws(Exception::class)
        fun setSiren(
            user: String,
            password: String,
            on: Boolean,
        ): SirenResult = session(user, password) { siren(on) }

        @Throws(Exception::class)
        fun setSmart(
            username: String,
            password: String,
            field: DvripSmartField?,
            expected: Int,
            target: Int,
        ): Change {
            if (field == null || field == DvripSmartField.TRACKING) return Change.NOT_SENT
            if (!field.valid(expected) || !field.valid(target) || expected == target) return Change.NOT_SENT
            return session(username, password) { smartChange(field, expected, target) }
        }

        @Throws(Exception::class)
        fun inspectDiagnostic(
            username: String,
            password: String,
            group: DiagnosticGroup?,
        ): Any? {
            if (group == null || compatibilityMode || closed) throw IOException("Invalid diagnostic request")
            return session(username, password) {
                val section = group.section
                if (section == null) info(group == DiagnosticGroup.STORAGE) else readConfig(1, section)
            }
        }

        @Throws(Exception::class)
        fun channels(
            username: String,
            password: String,
        ): Int? = session(username, password) { channelCount() }

        @JvmOverloads
        @Throws(Exception::class)
        fun archive(
            username: String,
            password: String,
            day: LocalDate?,
            channel: Int = 0,
        ): DvripArchiveCatalog {
            if (day == null || channel !in 0..LAST_CHANNEL) throw IOException("Invalid archive selection")
            return session(username, password) { catalog(day, channel) }
        }

        /** Selected catalog entry only. No file writes or automatic retries. */
        @Suppress("LongParameterList") // Preserve the existing archive consumer signature.
        @Throws(Exception::class)
        fun playArchive(
            username: String,
            password: String,
            entry: DvripArchiveCatalog.Entry?,
            channel: Int,
            from: LocalDateTime?,
            until: LocalDateTime?,
            consumer: ArchiveConsumer?,
        ): PlaybackEnd {
            if (compatibilityMode || closed || consumer == null) {
                throw IOException(
                    "Invalid or unsupported playback request",
                )
            }
            if (entry == null ||
                from == null ||
                until == null
            ) {
                throw IOException("Invalid or unsupported playback request")
            }
            val interval = ArchiveNavigation.Interval(from, until)
            if (!ArchivePlaybackWire.validInterval(
                    entry.name,
                    channel,
                    entry.begin,
                    entry.end,
                    interval,
                )
            ) {
                throw IOException("Invalid or unsupported playback request")
            }
            return session(
                username,
                password,
                Mode(PLAYBACK_MS),
            ) { Playback(this, entry, channel, interval).play(consumer) }
        }

        @Throws(Exception::class)
        fun monitorAlarms(
            username: String,
            password: String,
            listener: AlarmListener?,
        ) {
            monitorAlarms(username, password, SHORT_OBSERVATION, listener)
        }

        @Throws(Exception::class)
        fun monitorAlarms(
            username: String,
            password: String,
            seconds: Int,
            listener: AlarmListener?,
        ) {
            if (seconds !in
                setOf(SHORT_OBSERVATION, MEDIUM_OBSERVATION, LONG_OBSERVATION)
            ) {
                throw IOException("Invalid observation duration")
            }
            if (closed || compatibilityMode || listener == null) throw IOException("Alarm mode unavailable")
            val duration = seconds * SECOND_MS
            session(
                username,
                password,
                Mode(duration + ALARM_MARGIN_MS),
            ) { Observation(this, listener).monitor(duration) }
        }

        @Throws(Exception::class)
        fun controlPtz(
            username: String,
            password: String,
            controller: XmPtzSession,
        ) {
            if (closed || controller.closed()) return
            session(username, password, Mode(ptz = controller)) {
                checkNetwork()
                val deadline = Runnable(this@DvripLightingClient::close)
                try {
                    controller.connected(MotorLink(this, main, deadline))
                } finally {
                    main.removeCallbacks(deadline)
                }
            }
        }

        private fun microphoneAllowed() =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        @Throws(Exception::class)
        fun talk(
            username: String,
            password: String,
            listener: TalkListener,
        ): Int {
            if (compatibilityMode || closed) throw IOException("Talk requires a dedicated classic session")
            if (!microphoneAllowed()) throw IOException("Microphone permission unavailable")
            return session(username, password, Mode(TALK_MS, talk = true)) {
                checkNetwork()
                send(DvripTalkWire.control(sid, true))
                val ack = reply(DvripTalkWire.CLAIM_REPLY, 1, "OPTalk")
                if (!DvripLightingWire.success(ack.optInt("Ret", -1))) throw IOException("Talk claim rejected")
                checkNetwork()
                streamVoice(this, listener)
            }
        }

        private fun streamVoice(
            connection: Connection,
            listener: TalkListener,
        ): Int {
            val current = DvripTalkCapture(context)
            capture = current
            var drain: TalkDrain? = null
            try {
                if (closed) throw IOException("Talk cancelled")
                connection.send(DvripTalkWire.control(connection.sid, false))
                current.start()
                listener.recording()
                drain = TalkDrain(connection.socket, this::close)
                drain.start()
                return sendVoice(connection, current)
            } finally {
                try {
                    current.close()
                } finally {
                    capture = null
                    drain?.close()
                }
            }
        }

        private fun sendVoice(
            connection: Connection,
            current: DvripTalkCapture,
        ): Int {
            val start = SystemClock.elapsedRealtime()
            val end = start + TALK_LIMIT_MS
            var sent = 0
            while (!closed && sent < DvripTalkWire.MAX_PACKETS && SystemClock.elapsedRealtime() < end) {
                connection.checkNetwork()
                val pcm = current.nextBlock(end) ?: return sent
                try {
                    if (!readyToSend(connection, start + sent * BLOCK_MS, end)) break
                    connection.send(DvripTalkWire.audio(connection.sid, sent, pcm))
                    sent++
                } finally {
                    pcm.fill(0)
                }
            }
            return sent
        }

        private fun readyToSend(
            connection: Connection,
            at: Long,
            end: Long,
        ): Boolean {
            if (closed) return false
            val delay = at - SystemClock.elapsedRealtime()
            if (delay > 0) Thread.sleep(delay)
            connection.checkNetwork()
            return SystemClock.elapsedRealtime() < end && microphoneAllowed()
        }

        @Synchronized override fun close() {
            closed = true
            try {
                capture?.close()
            } finally {
                try {
                    socket?.close()
                } catch (_: IOException) {
                    // A failed or previously closed socket is never reused.
                } finally {
                    socket = null
                }
            }
        }
    }

/** Strict JSON parsing after byte and structure checks in the wire decoder. */
private object ReplyJson {
    fun parseObject(text: String): JSONObject {
        val tokener = JSONTokener(text)
        val value = tokener.nextValue()
        if (value !is JSONObject || tokener.nextClean() != '\u0000') throw IOException("JSON response")
        return value
    }

    fun sessionJson(
        body: ByteArray,
        sid: Int,
    ): JSONObject {
        var end = body.size
        while (end > 0 && body[end - 1].toInt().toChar() in "\u0000\n\r") end--
        val text =
            Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(body, 0, end))
                .toString()
        DvripLightingWire.validateJsonBounds(text)
        val reply = parseObject(text)
        if (reply.has("SessionID") &&
            DvripLightingWire.session(reply.optString("SessionID", "")) != sid
        ) {
            throw IOException("JSON session mismatch")
        }
        return reply
    }
}

/** A single socket and its authenticated session. The numeric identifier never crosses connections. */
private class Connection(
    val socket: Socket,
    val checkNetwork: () -> Unit,
) : PersonTracking.Port {
    var sid = 0
        private set
    private var transport: DvripCompatTransport? = null

    fun login(
        username: String,
        password: String,
        plain: Boolean,
    ) {
        val login =
            JSONObject()
                .put("EncryptType", "MD5")
                .put("LoginType", "DVRIP-Web")
                .put("UserName", username)
                .put("PassWord", DvripLightingWire.sofia(password))
        val packet = DvripLightingWire.encode(0, 0, DvripLightingWire.LOGIN, login.toString())
        send(if (plain) DvripCompatTransport.plainLogin(packet) else packet)
        val frame = readPacket(DvripLightingWire.LOGIN_REPLY, 0)
        val response = ReplyJson.parseObject(frame.json)
        val ret = DvripLightingWire.returnCode(response)
        if (!DvripLightingWire.success(ret)) throw DvripLightingClient.LoginDenied(ret)
        sid = DvripLightingWire.session(response.optString("SessionID", ""))
        if (frame.session != 0 && frame.session != sid) throw IOException("Session mismatch")
    }

    fun negotiate() {
        checkNetwork()
        transport = DvripCompatTransport.negotiate(socket.getInputStream(), socket.getOutputStream(), sid)
        checkNetwork()
    }

    fun send(packet: ByteArray) {
        val output = socket.getOutputStream()
        output.write(transport?.encode(packet) ?: packet)
        output.flush()
    }

    fun readPacket(
        id: Int,
        seq: Int,
    ): Frame {
        val input = socket.getInputStream()
        return transport?.read(input, id, seq) ?: DvripLightingWire.read(input, id, seq)
    }

    fun readJson(
        id: Int,
        seq: Int,
    ): JSONObject {
        val frame = readPacket(id, seq)
        val json = ReplyJson.parseObject(frame.json)
        if (frame.session != sid ||
            DvripLightingWire.session(json.optString("SessionID", "")) != sid
        ) {
            throw IOException("Response mismatch")
        }
        return json
    }

    fun reply(
        id: Int,
        seq: Int,
        name: String,
    ): JSONObject {
        val json = readJson(id, seq)
        if (name != json.optString("Name", "")) throw IOException("Response mismatch")
        return json
    }

    fun readConfig(
        seq: Int,
        section: Section,
    ): Any? {
        checkNetwork()
        val query =
            JSONObject()
                .put(
                    "Name",
                    section.key,
                ).put(section.key, JSONObject())
                .put("SessionID", DvripLightingWire.wireId(sid))
        send(DvripLightingWire.encode(sid, seq, DvripLightingWire.READ, query.toString()))
        val json = reply(DvripLightingWire.READ_REPLY, seq, section.key)
        return if (json.opt("Ret") == ACK) json.opt(section.key) else null
    }

    override fun read(
        seq: Int,
        field: DvripSmartField,
    ): Any? {
        val value = readConfig(seq, field.section)
        checkNetwork()
        return value
    }

    override fun write(
        seq: Int,
        field: DvripSmartField,
        original: Any?,
        expected: Int,
        target: Int,
    ): Boolean {
        val packet = DvripLightingWire.encodeSmartWrite(sid, seq, field, original, expected, target)
        checkNetwork()
        send(packet)
        return reply(DvripLightingWire.WRITE_REPLY, seq, field.section.key).opt("Ret") == ACK
    }
}

private fun Connection.info(storage: Boolean): Any? {
    val key = if (storage) "StorageInfo" else "SystemInfo"
    checkNetwork()
    send(DvripLightingWire.encodeDiagnosticInfo(sid, storage))
    val reply = reply(DvripLightingWire.INFO_REPLY, 1, key)
    return if (DvripLightingWire.success(reply.optInt("Ret", -1))) reply.opt(key) else null
}

private fun Connection.channelCount(): Int? {
    val info = info(false) as? JSONObject ?: return null
    return ChannelPolicy.count(info.opt("VideoInChannel"), info.opt("DigChannel"))
}

private fun Connection.abilities(seq: Int): Any? {
    checkNetwork()
    send(DvripLightingWire.encodeAbility(sid, seq))
    val reply = reply(DvripLightingWire.ABILITY_REPLY, seq, "SystemFunction")
    return if (DvripLightingWire.success(reply.optInt("Ret", -1))) reply.opt("SystemFunction") else null
}

private const val MOTION_SEQ = 3
private const val EXTENDED_SEQ = 4
private const val ABILITY_SEQ = 5

private fun Connection.smartStatus(): DvripSmartStatus {
    val track = readConfig(1, Section.TRACK)
    val human = readConfig(2, Section.HUMAN)
    val motion = readConfig(MOTION_SEQ, Section.MOTION)
    val extended = readConfig(EXTENDED_SEQ, Section.EXTENDED)
    val system = abilities(ABILITY_SEQ)
    checkNetwork()
    return DvripSmartStatus(track, human, motion, extended, system)
}

private fun Connection.smartChange(
    field: DvripSmartField,
    expected: Int,
    target: Int,
): Change {
    val disablingDetection = field == DvripSmartField.HUMAN && target == 0
    val needsCapability = field.requiresAbility()
    val allowed =
        when {
            disablingDetection -> DvripSmartField.TRACKING.read(readConfig(1, Section.TRACK)) == 0
            needsCapability -> field.allowedBy(DvripAlarmAbilities(abilities(1)))
            else -> true
        }
    if (!allowed) return Change.NOT_SENT
    val seq = if (disablingDetection || needsCapability) 2 else 1
    val fresh = readConfig(seq, field.section)
    return if (field.read(fresh) == expected) {
        val packet = DvripLightingWire.encodeSmartWrite(sid, seq + 1, field, fresh, expected, target)
        writeAndVerify(packet, seq + 1, field.section) { field.read(it) == target }
    } else {
        Change.NOT_SENT
    }
}

private fun Connection.writeAndVerify(
    packet: ByteArray,
    seq: Int,
    section: Section,
    matches: (Any?) -> Boolean,
): Change {
    checkNetwork()
    // Once a write might have reached the camera, report uncertainty instead of resending it.
    return try {
        send(packet)
        val ack = reply(DvripLightingWire.WRITE_REPLY, seq, section.key)
        if (ack.optInt("Ret", -1) != ACK) return Change.UNCERTAIN
        val observed = readConfig(seq + 1, section)
        checkNetwork()
        if (matches(observed)) Change.VERIFIED else Change.UNCERTAIN
    } catch (_: Exception) {
        Change.UNCERTAIN
    }
}

private fun Connection.siren(on: Boolean): SirenResult {
    if (!DvripAlarmAbilities(abilities(1)).siren) return SirenResult.NOT_SENT
    val packet = DvripLightingWire.encodeSiren(sid, on)
    checkNetwork()
    return try {
        send(packet)
        val ack = reply(DvripLightingWire.SIREN_REPLY, 2, "OPRemoteCtrl")
        if (DvripLightingWire.success(ack.optInt("Ret", -1))) SirenResult.ACKNOWLEDGED else SirenResult.UNCERTAIN
    } catch (_: Exception) {
        SirenResult.UNCERTAIN
    }
}

private class MotorLink(
    private val connection: Connection,
    private val main: Handler,
    private val deadline: Runnable,
) : XmPtzMove.Link {
    private var lastReply = 0

    override fun checkNetwork() = connection.checkNetwork()

    override fun send(
        sequence: Int,
        direction: Direction?,
    ) {
        lastReply = if (direction == null) sequence else sequence + 1
        if (!main.postDelayed(
                deadline,
                XmPtzMove.MAX_HOLD_MS + HOLD_MARGIN_MS,
            )
        ) {
            throw IOException("PTZ deadline unavailable")
        }
        connection.send(DvripLightingWire.panSession(connection.sid, sequence, direction))
    }

    override fun stop(
        sequence: Int,
        previous: Direction,
    ) {
        // Even after the UI has left, Stop belongs only on the originally authenticated socket.
        connection.send(DvripLightingWire.panStop(connection.sid, sequence, previous))
    }

    override fun acknowledge(sequence: Int) {
        val frame = connection.readPacket(DvripLightingWire.PTZ_REPLY, sequence)
        DvripLightingWire.confirmPan(frame, ReplyJson.parseObject(frame.json), connection.sid, sequence)
        if (sequence == lastReply) main.removeCallbacks(deadline)
    }
}

private fun Connection.startSequence(channel: Int): Int {
    if (channel == 0) return 1
    if (!ChannelPolicy.permits(channelCount(), channel)) throw DvripLightingClient.ChannelUnavailable()
    return 2
}

private const val EMPTY_QUERY = 109
private const val NO_FILES = 119

private fun Connection.catalog(
    day: LocalDate,
    channel: Int,
): DvripArchiveCatalog {
    val result = DvripArchiveCatalog(day)
    var seq = startSequence(channel)
    val pages = listOf(day, day.minusDays(1)).flatMap { date -> listOf(date to "h264", date to "h265") }
    try {
        for ((date, codec) in pages) {
            checkNetwork()
            send(DvripLightingWire.encodeArchive(sid, seq, date, codec, channel))
            val reply = readJson(DvripLightingWire.FILE_REPLY, seq++)
            val name = reply.optString("Name", "")
            val empty = name.isEmpty() && reply.optInt("Ret", -1) in setOf(EMPTY_QUERY, NO_FILES)
            if (name != "OPFileQuery" && name != "FileList" && !empty) throw IOException("Archive reply mismatch")
            result.accept(reply, date, codec)
        }
    } catch (_: Exception) {
        result.incomplete()
    }
    return result
}

private const val STREAM_TIMEOUT_MS = 8000
private const val STREAM_LIMIT_MS = 60_000L
private const val MAX_FRAMES = 131072

private class Playback(
    private val connection: Connection,
    private val entry: DvripArchiveCatalog.Entry,
    private val channel: Int,
    private val interval: ArchiveNavigation.Interval,
) {
    private val sid = connection.sid

    private enum class Action(
        val label: String,
        val id: Int,
    ) {
        CLAIM("Claim", ArchivePlaybackWire.CLAIM),
        START("Start", ArchivePlaybackWire.CONTROL),
        STOP("Stop", ArchivePlaybackWire.CONTROL),
    }

    private fun command(
        sequence: Int,
        action: Action,
    ): ByteArray {
        val parameter =
            JSONObject()
                .put("PlayMode", "ByName")
                .put("FileName", entry.name)
                .put("Channel", channel)
                .put("StreamType", 0)
                .put("Value", 0)
                .put("TransMode", "TCP")
        val body =
            JSONObject()
                .put("Action", action.label)
                .put("StartTime", DvripArchiveCatalog.wireTime(interval.start))
                .put("EndTime", DvripArchiveCatalog.wireTime(interval.end))
                .put("Parameter", parameter)
        val request =
            JSONObject()
                .put(
                    "Name",
                    "OPPlayBack",
                ).put("SessionID", DvripLightingWire.wireId(sid))
                .put("OPPlayBack", body)
        return ArchivePlaybackWire.command(sid, sequence, action.id, request.toString())
    }

    private fun read() = ArchivePlaybackWire.read(connection.socket.getInputStream(), sid)

    private fun exchange(
        sequence: Int,
        action: Action,
        id: Int,
    ) {
        connection.checkNetwork()
        connection.send(command(sequence, action))
        val frame = read()
        if (frame.id != id || frame.sequence != sequence) throw IOException("Playback reply mismatch")
        val reply = ReplyJson.sessionJson(frame.payload, sid)
        val wrongName = reply.has("Name") && reply.optString("Name", "") != "OPPlayBack"
        if (wrongName || reply.optInt("Ret", -1) != ACK) throw IOException("Playback rejected")
    }

    fun play(consumer: ArchiveConsumer): PlaybackEnd {
        val seq = connection.startSequence(channel)
        connection.socket.soTimeout = STREAM_TIMEOUT_MS
        exchange(seq, Action.CLAIM, ArchivePlaybackWire.CLAIM_REPLY)
        exchange(seq + 1, Action.START, ArchivePlaybackWire.CONTROL_REPLY)
        val result = receive(consumer)
        // Only normal completion sends Stop. Timeouts and cancellation close the entire session.
        connection.checkNetwork()
        try {
            connection.send(command(seq + 2, Action.STOP))
        } catch (_: IOException) {
            // The socket closes unconditionally in the surrounding session.
        }
        return result
    }

    private fun receive(consumer: ArchiveConsumer): PlaybackEnd {
        var bytes = 0L
        val deadline = SystemClock.elapsedRealtime() + STREAM_LIMIT_MS
        var completion: PlaybackEnd? = null
        var remaining = MAX_FRAMES
        while (completion == null && remaining-- > 0 && SystemClock.elapsedRealtime() < deadline) {
            connection.checkNetwork()
            val frame = read()
            completion =
                when (frame.id) {
                    ArchivePlaybackWire.END -> {
                        if (bytes == 0L) throw IOException("Empty playback")
                        PlaybackEnd.NATURAL_END
                    }
                    ArchivePlaybackWire.MEDIA -> {
                        val payload = frame.payload
                        bytes += payload.size
                        when {
                            bytes > ArchivePlaybackWire.MAX_TOTAL -> PlaybackEnd.LIMIT
                            payload.isNotEmpty() && !consumer.accept(payload) -> PlaybackEnd.CONSUMER_STOP
                            else -> null
                        }
                    }
                    else -> throw IOException("Unexpected playback frame")
                }
        }
        return completion ?: PlaybackEnd.LIMIT
    }
}

private const val OBSERVATION_FRAMES = 8192
private const val HEARTBEAT_MS = 5_000L

/** Bounded observation with one outstanding acknowledgement and no camera configuration changes. */
private class Observation(
    private val connection: Connection,
    private val listener: AlarmListener,
) {
    private var subscribed = false
    private var seq = 1
    private var pending = 1
    private var ackDeadline = 0L
    private var heartbeat = Long.MAX_VALUE

    fun monitor(duration: Long) {
        val socket = connection.socket
        socket.soTimeout = SECOND_MS.toInt()
        connection.checkNetwork()
        connection.send(DvripLightingWire.encodeAlarm(connection.sid, 1, true))
        val deadline = SystemClock.elapsedRealtime() + duration
        ackDeadline = SystemClock.elapsedRealtime() + HEARTBEAT_MS
        var remaining = OBSERVATION_FRAMES
        while (remaining-- > 0 && SystemClock.elapsedRealtime() < deadline) {
            connection.checkNetwork()
            poll(SystemClock.elapsedRealtime())
            val frame = AlarmWire.read(socket.getInputStream(), connection.sid) ?: continue
            val reply = ReplyJson.sessionJson(frame.body, connection.sid)
            if (frame.id == AlarmWire.EVENT) event(reply) else acknowledge(frame, reply)
        }
        if (!subscribed) throw IOException("Alarm subscription not acknowledged")
    }

    private fun poll(now: Long) {
        if (pending != 0 && now >= ackDeadline) throw IOException("Alarm acknowledgement timeout")
        if (subscribed && pending == 0 && now >= heartbeat) {
            pending = ++seq
            connection.send(DvripLightingWire.encodeAlarm(connection.sid, seq, false))
            ackDeadline = SystemClock.elapsedRealtime() + HEARTBEAT_MS
        }
    }

    private fun event(reply: JSONObject) {
        if (!subscribed || reply.optString("Name", "") != "AlarmInfo") return
        val body = reply.optJSONObject("AlarmInfo") ?: return
        val status = body.opt("Status") as? String ?: return
        val channel = body.opt("Channel").takeUnless { it === JSONObject.NULL }
        val code = body.opt("Event").takeUnless { it === JSONObject.NULL }
        if (channel != null && channel !is Int && channel !is Long) return
        val number = (channel as? Number)?.toLong()
        if (number != null && number !in 0L..LAST_CHANNEL.toLong()) return
        if (code == null || code is String) listener.event(number?.toInt(), code as? String, status)
    }

    private fun acknowledge(
        frame: AlarmWire.Frame,
        reply: JSONObject,
    ) {
        val expected = if (subscribed) AlarmWire.HEARTBEAT_REPLY else AlarmWire.SUBSCRIBE_REPLY
        val matching = frame.sequence == 0 || frame.sequence == pending
        if (pending == 0 || frame.id != expected || !matching) throw IOException("Unexpected alarm acknowledgement")
        if (!DvripLightingWire.success(reply.optInt("Ret", -1))) throw IOException("Alarm subscription rejected")
        pending = 0
        heartbeat = SystemClock.elapsedRealtime() + HEARTBEAT_MS
        if (!subscribed) {
            subscribed = true
            listener.ready()
        }
    }
}
