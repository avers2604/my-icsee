package myicsee.app.camera

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import myicsee.core.DvripJsonGuard
import java.io.IOException

private const val MAX_SEQUENCE = 5

/** Read-only candidate; not wired into real camera requests until fixture parity is established. */
internal class DvripReadEnvelope private constructor(
    val ret: Int,
    val sectionValue: JsonElement?,
    val raw: JsonObject,
) {
    override fun toString(): String = "DvripReadEnvelope(redacted)"

    companion object {
        private val decimal = Regex("-?(0|[1-9][0-9]*)")

        @Throws(IOException::class)
        fun parse(
            frame: DvripLightingWire.Frame,
            session: Int,
            section: DvripLightingWire.Section,
        ): DvripReadEnvelope {
            val wrongSession = session == 0 || frame.session != session
            if (wrongSession ||
                frame.id != DvripLightingWire.READ_REPLY ||
                frame.sequence !in 1..MAX_SEQUENCE
            ) {
                throw IOException("DVRIP read envelope")
            }
            if (!DvripJsonGuard.valid(frame.json)) throw IOException("DVRIP invalid JSON")
            return decode(frame.json, section, session)
        }

        private fun parseBody(json: String): JsonObject =
            try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (
                _: SerializationException,
            ) {
                null
            } ?: throw IOException("DVRIP JSON rejected")

        private fun decode(
            json: String,
            section: DvripLightingWire.Section,
            session: Int,
        ): DvripReadEnvelope {
            val body = parseBody(json)

            fun string(key: String): String? = (body[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val name = string("Name")
            val sid = string("SessionID")
            if (name != section.key ||
                DvripLightingWire.session(sid) != session
            ) {
                throw IOException("DVRIP response mismatch")
            }
            val token = (body["Ret"] as? JsonPrimitive)?.takeUnless { it.isString }?.content
            val ret = token?.takeIf { decimal.matches(it) }?.toIntOrNull() ?: throw IOException("DVRIP response type")
            return DvripReadEnvelope(ret, body[section.key], body)
        }
    }
}
