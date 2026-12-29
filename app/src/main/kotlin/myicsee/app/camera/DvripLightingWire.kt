package myicsee.app.camera

import myicsee.app.camera.DvripLightSession.Step
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.core.AlarmWire
import myicsee.core.DvripJsonGuard
import myicsee.core.ObservationPolicy
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale

/** Typed DVRIP requests. Only login and reads accept an externally constructed JSON object. */
@Suppress("TooManyFunctions") // One Java-compatible entry point for each typed wire command.
internal object DvripLightingWire {
    const val PTZ = 1400
    const val PTZ_REPLY = 1401
    const val MAX_PTZ_SEQUENCE = 4096
    const val LOGIN = 1000
    const val LOGIN_REPLY = 1001
    const val READ = 1042
    const val READ_REPLY = 1043
    const val WRITE = 1040
    const val WRITE_REPLY = 1041
    const val ABILITY = 1360
    const val ABILITY_REPLY = 1361
    const val SIREN = 4000
    const val SIREN_REPLY = 4001
    const val FILE_QUERY = 1440
    const val FILE_REPLY = 1441
    const val INFO = 1020
    const val INFO_REPLY = 1021
    const val MAX = 32768
    private const val BYTE_MASK = 0xff
    private const val WORD_MASK = 0xffff
    const val CHANNEL_ABILITY = 1362
    private const val CHANNEL_ABILITY_REPLY = 1363
    private const val LAST_PTZ_QUERY = 3
    private const val VERIFIED_WRITE_SEQUENCE = 3
    private const val MAX_QUERY_SEQUENCE = 5
    private const val LEGACY_ARCHIVE_LIMIT = 4
    private const val LAST_CHANNEL = 63
    private const val SUCCESS = 100
    private const val ACK = 515
    private const val HEADER_SIZE = 20
    private const val MIN_LENGTH = 3
    private const val HEX = 16
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val statusPattern = Regex("[0-9]{1,5}")
    private val sessionPattern = Regex("0[xX][0-9a-fA-F]{1,8}")

    enum class Section(
        @JvmField val key: String,
    ) {
        PARAMETERS("Camera.Param"),
        EXTENDED("Camera.ParamEx"),
        TRACK("Detect.DetectTrack"),
        HUMAN("Detect.HumanDetection"),
        MOTION("Detect.MotionDetect"),
        RECORD("Record"),
        IMAGE("AVEnc.VideoColor"),
        SPEAKER("fVideo.Volume"),
        MIC("fVideo.InVolume"),
        MIC_ALT("fVideo.VolumeIn"),
        WHITE("Camera.WhiteLight"),
    }

    class Frame(
        @JvmField val session: Int,
        @JvmField val sequence: Int,
        @JvmField val id: Int,
        @JvmField val json: String,
    )

    @JvmStatic
    @Throws(Exception::class)
    fun sofia(password: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(password.toByteArray())
        return buildString {
            for (i in digest.indices step 2) {
                val pair = (digest[i].toInt() and BYTE_MASK) + (digest[i + 1].toInt() and BYTE_MASK)
                append(ALPHABET[pair % ALPHABET.length])
            }
        }
    }

    fun trackingRead(
        session: Int,
        sequence: Int,
        section: Section,
    ): ByteArray {
        val supported = section == Section.TRACK || section == Section.HUMAN
        if (!supported || session == 0 || sequence !in 1..PersonTracking.LAST_READ) {
            throw IOException("Invalid tracking read")
        }
        val payload = query(session, section.key).put(section.key, JSONObject())
        return encodeFrame(session, sequence, READ, payload.toString())
    }

    fun extendedRead(
        session: Int,
        sequence: Int,
    ): ByteArray {
        if (session == 0 || Step.entries.none { it.fresh == sequence || it.verify == sequence }) {
            throw IOException("Invalid light read")
        }
        val key = Section.EXTENDED.key
        return encodeFrame(session, sequence, READ, query(session, key).put(key, JSONObject()).toString())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun encode(
        session: Int,
        sequence: Int,
        id: Int,
        json: String,
    ): ByteArray {
        val allowed =
            when (id) {
                LOGIN -> session == 0 && sequence == 0
                READ -> session != 0 && sequence in 1..MAX_QUERY_SEQUENCE
                else -> false
            }
        if (!allowed) throw IOException("DVRIP request denied")
        return encodeFrame(session, sequence, id, json)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun pan(
        sid: Int,
        sequence: Int,
        direction: Direction?,
    ): ByteArray {
        if (sequence !in 1..2 || (sequence == 2 && direction != null)) throw IOException("Invalid PTZ action")
        return panSession(sid, sequence, direction)
    }

    @JvmStatic
    @Throws(Exception::class)
    @JvmOverloads
    fun panSession(
        sid: Int,
        sequence: Int,
        direction: Direction?,
        command: XmPtzCommand = XmPtzCommand(),
    ): ByteArray {
        if (sid == 0 || sequence !in 1..MAX_PTZ_SEQUENCE) throw IOException("Invalid session PTZ action")
        if (sequence == MAX_PTZ_SEQUENCE && direction != null) throw IOException("Invalid session PTZ action")
        if (direction != null && !command.motor.allows(direction)) throw IOException("Unsupported PTZ axis")
        return panPacket(sid, sequence, direction, direction == null, command)
    }

    @JvmStatic
    @Throws(Exception::class)
    @JvmOverloads
    fun panStop(
        sid: Int,
        sequence: Int,
        previous: Direction?,
        command: XmPtzCommand = XmPtzCommand(),
    ): ByteArray {
        if (sid == 0 || sequence !in 2..MAX_PTZ_SEQUENCE || previous == null) {
            throw IOException(
                "Invalid paired PTZ stop",
            )
        }
        return panPacket(sid, sequence, previous, true, command)
    }

    // Stop repeats the speed and direction with Preset -1. Only a separate Stop uses the direction fallback.
    private fun panPacket(
        sid: Int,
        sequence: Int,
        direction: Direction?,
        stop: Boolean,
        command: XmPtzCommand,
    ): ByteArray {
        val standalone = if (command.motor.allows(Direction.UP)) Direction.UP else Direction.LEFT
        val action =
            when (direction ?: standalone) {
                Direction.LEFT -> "DirectionLeft"
                Direction.RIGHT -> "DirectionRight"
                Direction.UP -> "DirectionUp"
                Direction.DOWN -> "DirectionDown"
            }
        val params =
            JSONObject()
                .put("Channel", command.motor.channel)
                .put("Step", command.speed.step)
                .put(
                    "Preset",
                    if (stop) -1 else WORD_MASK,
                ).put("Tour", 0)
                .put("MenuOpts", "Enter")
                .put("Pattern", "SetBegin")
                .put(
                    "POINT",
                    JSONObject()
                        .put("bottom", 0)
                        .put("left", 0)
                        .put("right", 0)
                        .put("top", 0),
                ).put("AUX", JSONObject().put("Number", 0).put("Status", "On"))
        val body = JSONObject().put("Command", action).put("Parameter", params)
        val request =
            JSONObject()
                .put("Name", "OPPTZControl")
                .put("OPPTZControl", body)
                .put("SessionID", wireId(sid))
        return encodeFrame(sid, sequence, PTZ, request.toString())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun returnCode(response: JSONObject): Int {
        val code =
            when (val value = response.opt("Ret")) {
                is Int -> value
                is String -> value.takeIf(statusPattern::matches)?.toIntOrNull()
                else -> null
            }
        return code?.takeIf { it in 0..WORD_MASK } ?: throw IOException("Malformed DVRIP return code")
    }

    @JvmStatic fun success(code: Int) = code == SUCCESS || code == ACK

    @JvmStatic
    @Throws(IOException::class)
    fun confirmPan(
        frame: Frame,
        ack: JSONObject,
        sid: Int,
        seq: Int,
    ) {
        // Some firmwares respond with an empty Name. Always require the full PTZ header and session.
        val header = frame.id == PTZ_REPLY && frame.sequence == seq && frame.session == sid
        val name = ack.opt("Name")
        if (!header || session(ack.optString("SessionID", "")) != sid || name !in setOf("", "OPPTZControl")) {
            throw IOException("PTZ command not confirmed")
        }
        if (!success(returnCode(ack))) throw IOException("PTZ command not confirmed")
    }

    @JvmStatic
    @Throws(Exception::class)
    @JvmOverloads
    fun encodeWhiteWrite(
        session: Int,
        freshRoot: Any?,
        expected: String?,
        target: String?,
        step: Step? = null,
    ): ByteArray {
        if (session == 0 || step == Step.QUICK) throw IOException("DVRIP session")
        val patched =
            DvripWhiteLight.patch(
                freshRoot,
                expected,
                target,
            ) ?: throw IOException("DVRIP white light transition denied")
        return write(session, step?.write ?: 2, Section.EXTENDED.key, patched)
    }

    @Suppress("LongParameterList") // Explicitly tie the continued write to the confirmed capability.
    fun encodeQuickWhiteWrite(
        session: Int,
        fresh: Any?,
        expected: Boolean,
        channels: Int?,
        system: Any?,
        step: Step? = null,
    ): ByteArray {
        if (session == 0 || (step != null && step != Step.QUICK)) throw IOException("DVRIP session")
        val patched =
            DvripQuickLight.patch(fresh, expected, channels, system)
                ?: throw IOException("DVRIP quick light transition denied")
        return write(session, step?.write ?: DvripQuickLight.WRITE, Section.EXTENDED.key, patched)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeTrackingWrite(
        session: Int,
        fresh: Any?,
        expected: Int,
        target: Int,
    ) = encodeSmartWrite(session, DvripSmartField.TRACKING, fresh, expected, target)

    @JvmStatic
    @Throws(Exception::class)
    fun encodeSmartWrite(
        session: Int,
        field: DvripSmartField?,
        fresh: Any?,
        expected: Int,
        target: Int,
    ) = encodeSmartWrite(session, 2, field, fresh, expected, target)

    @JvmStatic
    @Throws(Exception::class)
    @Suppress("LongParameterList") // Preserve explicit sequence, field and before/after values at the Java boundary.
    fun encodeSmartWrite(
        session: Int,
        sequence: Int,
        field: DvripSmartField?,
        fresh: Any?,
        expected: Int,
        target: Int,
    ): ByteArray {
        if (session == 0 || field == null) throw IOException("DVRIP session or field")
        if (sequence !in 2..VERIFIED_WRITE_SEQUENCE &&
            (expected == target || !PersonTracking.allowsWrite(sequence, field, target))
        ) {
            throw IOException("DVRIP tracking step")
        }
        val patched = field.patch(fresh, expected, target) ?: throw IOException("DVRIP smart transition denied")
        return write(session, sequence, field.section.key, patched)
    }

    private fun write(
        session: Int,
        sequence: Int,
        key: String,
        patched: Any,
    ): ByteArray {
        val envelope = JSONObject().put("Name", key).put(key, patched).put("SessionID", wireId(session))
        return encodeFrame(session, sequence, WRITE, envelope.toString())
    }

    fun wireId(session: Int): String = String.format(Locale.ROOT, "0x%08x", session)

    private fun query(
        sid: Int,
        key: String,
    ) = JSONObject().put("Name", key).put("SessionID", wireId(sid))

    fun encodePtzQuery(
        sid: Int,
        sequence: Int,
        read: XmPtzRouting.Query,
    ): ByteArray {
        val allowed =
            when (read) {
                XmPtzRouting.Query.SYSTEM -> sequence == 1
                XmPtzRouting.Query.MOTOR -> sequence == 2
                XmPtzRouting.Query.CHANNELS -> sequence in 2..LAST_PTZ_QUERY
            }
        if (sid == 0 || !allowed) throw IOException("Invalid PTZ capability request")
        return encodeFrame(sid, sequence, read.request, query(sid, read.key).toString())
    }

    private fun abilitySequence(sequence: Int) =
        sequence == 1 ||
            sequence == 2 ||
            sequence == DvripQuickLight.INSPECT_SUPPORT ||
            sequence == MAX_QUERY_SEQUENCE ||
            sequence == Step.QUICK.count + 1

    @JvmStatic
    @Throws(Exception::class)
    fun encodeAbility(
        session: Int,
        sequence: Int,
    ): ByteArray {
        if (session == 0 || !abilitySequence(sequence)) {
            throw IOException(
                "Ability request denied",
            )
        }
        return encodeFrame(session, sequence, ABILITY, query(session, "SystemFunction").toString())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeSiren(
        session: Int,
        on: Boolean,
    ): ByteArray {
        if (session == 0) throw IOException("DVRIP session")
        val body =
            JSONObject()
                .put("Type", "ManuIntelAlarm")
                .put("msg", if (on) "0x00000001" else "0x00000000")
                .put("P1", "0x00000000")
                .put("P2", "0x00000000")
        val envelope = query(session, "OPRemoteCtrl").put("OPRemoteCtrl", body)
        return encodeFrame(session, 2, SIREN, envelope.toString())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeSystemInfo(sid: Int) = encodeDiagnosticInfo(sid, false)

    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun encodeDiagnosticInfo(
        sid: Int,
        storage: Boolean,
        sequence: Int = 1,
    ): ByteArray {
        val optionalLightRead = !storage && lightInfo(sequence)
        if (sid == 0 || (sequence != 1 && !optionalLightRead)) throw IOException("Diagnostic session")
        val info = query(sid, if (storage) "StorageInfo" else "SystemInfo")
        return encodeFrame(sid, sequence, INFO, info.toString())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeArchive(
        sid: Int,
        seq: Int,
        day: LocalDate?,
        codec: String?,
    ): ByteArray {
        if (seq !in 1..LEGACY_ARCHIVE_LIMIT) throw IOException("Legacy archive sequence")
        return encodeArchive(sid, seq, day, codec, 0)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeArchive(
        sid: Int,
        seq: Int,
        day: LocalDate?,
        codec: String?,
        channel: Int,
    ): ByteArray {
        if (sid == 0 ||
            seq !in 1..MAX_QUERY_SEQUENCE ||
            channel !in 0..LAST_CHANNEL
        ) {
            throw IOException("Archive query denied")
        }
        if (day == null || (codec != "h264" && codec != "h265")) throw IOException("Archive query denied")
        val body =
            JSONObject()
                .put("BeginTime", DvripArchiveCatalog.wireTime(day.atStartOfDay()))
                .put("EndTime", DvripArchiveCatalog.wireTime(day.plusDays(1).atStartOfDay().minusSeconds(1)))
                .put(
                    "Channel",
                    channel,
                ).put("DriverTypeMask", "0x0000FFFF")
                .put("Event", "*")
                .put("Type", codec)
                .put("StreamType", "0x00000000")
        return encodeFrame(sid, seq, FILE_QUERY, query(sid, "OPFileQuery").put("OPFileQuery", body).toString())
    }

    @JvmStatic
    @Throws(Exception::class)
    fun encodeAlarm(
        session: Int,
        seq: Int,
        subscribe: Boolean,
    ): ByteArray {
        if (session == 0 ||
            seq !in 1..ObservationPolicy.MAX_ALARM_SEQUENCE ||
            (subscribe != (seq == 1))
        ) {
            throw IOException("Alarm request denied")
        }
        val body = query(session, if (subscribe) "" else "KeepAlive")
        return encodeFrame(session, seq, if (subscribe) AlarmWire.SUBSCRIBE else AlarmWire.HEARTBEAT, body.toString())
    }

    private fun encodeFrame(
        session: Int,
        sequence: Int,
        id: Int,
        json: String,
    ): ByteArray {
        val bytes = json.toByteArray()
        if (bytes.size !in 2..MAX - 2) throw IOException("DVRIP length")
        return ByteBuffer
            .allocate(HEADER_SIZE + bytes.size + 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(BYTE_MASK.toByte())
            .put(1)
            .putShort(0)
            .putInt(session)
            .putInt(sequence)
            .putShort(0)
            .putShort(id.toShort())
            .putInt(bytes.size + 2)
            .put(bytes)
            .put('\n'.code.toByte())
            .put(0)
            .array()
    }

    private fun lightInfo(sequence: Int) =
        sequence == DvripQuickLight.INSPECT_INFO || Step.entries.any { it.count == sequence }

    private fun writeReply(sequence: Int) =
        sequence in 2..VERIFIED_WRITE_SEQUENCE ||
            sequence == DvripQuickLight.WRITE ||
            Step.entries.any { it.write == sequence } ||
            PersonTracking.allowsWrite(sequence, DvripSmartField.TRACKING, 0) ||
            PersonTracking.allowsWrite(sequence, DvripSmartField.TRACKING, 1)

    private fun validReply(
        id: Int,
        sequence: Int,
    ) = when (id) {
        LOGIN_REPLY, READ_REPLY -> true
        PTZ_REPLY -> sequence in 1..MAX_PTZ_SEQUENCE
        FILE_REPLY -> sequence in 1..MAX_QUERY_SEQUENCE
        INFO_REPLY -> sequence == 1 || lightInfo(sequence)
        DvripTalkWire.CLAIM_REPLY -> sequence == 1
        WRITE_REPLY -> writeReply(sequence)
        ABILITY_REPLY -> abilitySequence(sequence)
        CHANNEL_ABILITY_REPLY -> sequence in 2..LAST_PTZ_QUERY
        SIREN_REPLY -> sequence == 2
        else -> false
    }

    @JvmStatic
    @Throws(IOException::class)
    fun read(
        raw: InputStream,
        expectedId: Int,
        sequence: Int,
    ): Frame {
        val header = DvripPacketInput.readExact(raw, HEADER_SIZE)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val magic = b.get().toInt() and BYTE_MASK
        val version = b.get().toInt() and BYTE_MASK
        val reserved = b.short.toInt()
        val sid = b.int
        val seq = b.int
        val flags = b.short.toInt()
        val id = b.short.toInt() and WORD_MASK
        val len = b.int
        val headerValid = magic == BYTE_MASK && version in 0..1 && reserved == 0 && flags == 0
        val expected = id == expectedId && seq == sequence && validReply(id, seq)
        if (!headerValid || !expected || len !in MIN_LENGTH..MAX) throw IOException("DVRIP response header")
        val payload = DvripPacketInput.readExact(raw, len)
        if (payload.last().toInt() != 0) throw IOException("DVRIP terminator")
        val end = if (payload[len - 2].toInt() == '\n'.code) len - 2 else len - 1
        val json =
            Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(payload, 0, end))
                .toString()
        validateJsonBounds(json)
        return Frame(sid, seq, id, json)
    }

    /** Strict bounded object syntax, including decoded duplicate keys, before JSONObject parsing. */
    @JvmStatic
    @Throws(IOException::class)
    fun validateJsonBounds(json: String?) {
        if (json == null || !DvripJsonGuard.valid(json)) throw IOException("Invalid DVRIP JSON")
    }

    @JvmStatic
    @Throws(IOException::class)
    fun session(raw: String?): Int {
        if (raw == null || !sessionPattern.matches(raw)) throw IOException("Invalid session")
        val id = raw.substring(2).toLong(HEX).toInt()
        if (id == 0) throw IOException("Empty session")
        return id
    }
}
