package myicsee.app.camera

import myicsee.core.DvripCipher
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Base64

/** Optional authenticated XM compatibility transport. Never retry a failed negotiation in plaintext. */
internal class DvripCompatTransport private constructor(
    private val sid: Int,
    private val offset: Int,
    private val encrypted: Boolean,
    private val exemptions: Set<Int>,
) {
    private class Raw(
        val version: Int,
        val body: ByteArray,
    )

    @Throws(Exception::class)
    fun encode(logical: ByteArray): ByteArray {
        if (logical.size < MIN_PACKET) throw IOException("Invalid logical packet")
        val b = ByteBuffer.wrap(logical).order(ByteOrder.LITTLE_ENDIAN)
        val session = b.getInt(SESSION_OFFSET)
        val seq = b.getInt(SEQUENCE_OFFSET)
        val id = b.getShort(COMMAND_OFFSET).toInt() and WORD_MASK
        val len = b.getInt(LENGTH_OFFSET)
        val maxSequence =
            when (id) {
                DvripLightingWire.PTZ -> DvripLightingWire.MAX_PTZ_SEQUENCE
                DvripLightingWire.READ -> PersonTracking.LAST_READ
                DvripLightingWire.WRITE -> PersonTracking.LAST_WRITE
                DvripLightingWire.ABILITY -> DvripLightSession.Step.QUICK.count + 1
                else -> MAX_SEQUENCE
            }
        if (session != sid ||
            seq !in 1..maxSequence ||
            len != logical.size - HEADER_SIZE
        ) {
            throw IOException("Invalid logical packet")
        }
        val body = logical.copyOfRange(HEADER_SIZE, logical.size)
        val use = encrypted && id !in exemptions
        return frame(sid, seq + offset, id, if (use) 1 else 0, if (use) DvripCipher.encode(body) else body)
    }

    @Throws(Exception::class)
    fun read(
        input: InputStream,
        replyId: Int,
        seq: Int,
    ): DvripLightingWire.Frame {
        val raw = receive(input, sid, seq + offset, replyId)
        val required = encrypted && replyId !in exemptions && replyId - 1 !in exemptions
        if (required && raw.version != 1) throw IOException("Unexpected plaintext response")
        val encoded = raw.body.isNotEmpty() && raw.body.first().toInt() != '{'.code
        val decode = required || (encrypted && raw.version == 1 && encoded)
        val body = if (decode) DvripCipher.decode(raw.body) else raw.body
        // Re-use strict frame and JSON checks after mapping back to the logical sequence.
        return DvripLightingWire.read(ByteArrayInputStream(frame(sid, seq, replyId, 0, body)), replyId, seq)
    }

    companion object {
        private const val HEADER_SIZE = 20
        private const val MIN_PACKET = 23
        private const val SESSION_OFFSET = 4
        private const val SEQUENCE_OFFSET = 8
        private const val COMMAND_OFFSET = 14
        private const val LENGTH_OFFSET = 16
        private const val MAX_SEQUENCE = 5
        private const val BYTE_MASK = 255
        private const val WORD_MASK = 65535
        private const val RANDOM_LENGTH = 3
        private const val CLAIM = 1413
        private const val CLAIM_REPLY = 1414
        private const val MAX_EXEMPTIONS = 256

        private fun frame(
            sid: Int,
            sequence: Int,
            id: Int,
            version: Int,
            body: ByteArray,
        ): ByteArray {
            if (body.size > DvripLightingWire.MAX) throw IOException("DVRIP body size")
            return ByteBuffer
                .allocate(HEADER_SIZE + body.size)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put(BYTE_MASK.toByte())
                .put(version.toByte())
                .putShort(0)
                .putInt(sid)
                .putInt(sequence)
                .putShort(0)
                .putShort(id.toShort())
                .putInt(body.size)
                .put(body)
                .array()
        }

        private fun jsonBody(json: JSONObject) = (json.toString() + "\n\u0000").toByteArray()

        @JvmStatic fun plainLogin(packet: ByteArray): ByteArray = packet.clone().apply { this[1] = 0 }

        private fun receive(
            stream: InputStream,
            sid: Int,
            seq: Int,
            id: Int,
        ): Raw {
            val input = DataInputStream(stream)
            val header = ByteArray(HEADER_SIZE).also(input::readFully)
            val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val magic = b.get().toInt() and BYTE_MASK
            val version = b.get().toInt() and BYTE_MASK
            val validHeader = magic == BYTE_MASK && version in 0..1 && b.short.toInt() == 0
            val validSession = b.int == sid && b.int == seq
            val validReply = b.short.toInt() == 0 && (b.short.toInt() and WORD_MASK) == id
            if (!validHeader || !validSession || !validReply) throw IOException("DVRIP response mismatch")
            val length = b.int
            if (length !in 0..DvripLightingWire.MAX) throw IOException("DVRIP response size")
            return Raw(version, ByteArray(length).also(input::readFully))
        }

        private fun text(body: ByteArray): String {
            var end = body.size
            while (end > 0 && body[end - 1].toInt().toChar() in "\u0000\n\r \t") end--
            return Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(body, 0, end))
                .toString()
                .trim { it <= ' ' }
        }

        private fun parse(text: String): JSONObject {
            DvripLightingWire.validateJsonBounds(text)
            val tokener = JSONTokener(text)
            val value = tokener.nextValue()
            if (value !is JSONObject || tokener.nextClean() != '\u0000') throw IOException("Invalid response")
            return value
        }

        private fun claim(session: String): JSONObject {
            val random = ByteArray(RANDOM_LENGTH).also(SecureRandom()::nextBytes)
            val parameter =
                JSONObject()
                    .put(
                        "Channel",
                        0,
                    ).put("CombinMode", "CONNECT_ALL")
                    .put("StreamType", "Main")
                    .put("TransMode", "TCP")
            return JSONObject()
                .put("Name", "OPMonitor")
                .put("SessionID", session)
                .put("OPMonitor", JSONObject().put("Action", "Claim").put("Parameter", parameter))
                .put("DHParameter", JSONObject().put("RandomStrA", Base64.getEncoder().encodeToString(random)))
        }

        private fun exemptions(reply: JSONObject): Set<Int> {
            val ids = reply.optJSONArray("NotEncryptMsgID")
            if (ids == null || ids.length() > MAX_EXEMPTIONS) throw IOException("Missing encryption negotiation")
            return buildSet {
                for (i in 0 until ids.length()) {
                    val n =
                        when (val value = ids.get(i)) {
                            is Int -> value.toLong()
                            is Long -> value
                            else -> -1L
                        }
                    if (n !in 0L..WORD_MASK.toLong()) throw IOException("Invalid message exception")
                    add(n.toInt())
                }
            }
        }

        @JvmStatic
        @Throws(Exception::class)
        fun negotiate(
            input: InputStream,
            out: OutputStream,
            sid: Int,
        ): DvripCompatTransport {
            if (sid == 0) throw IOException("Missing authenticated session")
            val session = DvripLightingWire.wireId(sid)
            var seq = 1
            val query = JSONObject().put("Name", "SystemInfo").put("SessionID", session)
            out.write(frame(sid, seq, DvripLightingWire.INFO, 0, jsonBody(query)))
            out.flush()
            val probe = text(receive(input, sid, seq, DvripLightingWire.INFO_REPLY).body)
            if (probe.isNotEmpty()) {
                if (parse(probe).length() != 0) return DvripCompatTransport(sid, 1, false, emptySet())
                seq++ // An empty JSON object consumes the sequence number, unlike a zero-byte probe.
            }
            out.write(frame(sid, seq, CLAIM, 0, jsonBody(claim(session))))
            out.flush()
            val reply = parse(text(receive(input, sid, seq, CLAIM_REPLY).body))
            if (!DvripLightingWire.success(reply.optInt("Ret", -1))) throw IOException("Negotiation rejected")
            return DvripCompatTransport(sid, seq, true, exemptions(reply))
        }
    }
}
