package myicsee.app.camera

import myicsee.core.G711Alaw
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Dedicated classic DVRIP talk connection. Only Claim, Start, and bounded audio frames. */
internal object DvripTalkWire {
    const val CLAIM = 1434
    const val CLAIM_REPLY = 1435
    const val START = 1430
    const val DATA = 1432
    const val MAX_PACKETS = 200 // Eight seconds at 40 ms per packet.
    private const val HEADER_BYTES = 20
    private const val MAX_PAYLOAD_BYTES = 1024
    private const val FIRST_AUDIO_SEQUENCE = 3

    private fun frame(
        sid: Int,
        sequence: Int,
        command: Int,
        body: ByteArray,
    ): ByteArray {
        if (sid == 0 || sequence !in 1..MAX_PACKETS + 2 || body.size > MAX_PAYLOAD_BYTES) {
            throw IOException("Talk frame bounds")
        }
        return ByteBuffer
            .allocate(HEADER_BYTES + body.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(-1)
            .put(0)
            .putShort(0)
            .putInt(sid)
            .putInt(sequence)
            .putShort(0)
            .putShort(command.toShort())
            .putInt(body.size)
            .put(body)
            .array()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun control(
        sid: Int,
        claim: Boolean,
    ): ByteArray {
        val talk =
            JSONObject()
                .put("Action", if (claim) "Claim" else "Start")
                .put("AudioFormat", JSONObject().put("EncodeType", "G711_ALAW"))
        val body =
            JSONObject()
                .put("Name", "OPTalk")
                .put("SessionID", String.format(Locale.ROOT, "0x%08x", sid))
                .put("OPTalk", talk)
        return frame(sid, if (claim) 1 else 2, if (claim) CLAIM else START, "$body\n\u0000".toByteArray())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun audio(
        sid: Int,
        index: Int,
        pcm: ShortArray,
    ): ByteArray {
        if (index !in 0 until MAX_PACKETS || pcm.size != G711Alaw.SAMPLES_PER_PACKET) {
            throw IOException("Talk audio bounds")
        }
        return frame(sid, index + FIRST_AUDIO_SEQUENCE, DATA, G711Alaw.talkPayload(G711Alaw.encodeBlock(pcm)))
    }
}
