package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Operation
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.app.camera.OnvifMediaCodec.Profile
import java.io.IOException

/** Magnitudes in the ONVIF generic pan/tilt velocity space. No unchecked user float enters SOAP. */
@Suppress("MagicNumber")
internal enum class PanSpeed(
    val magnitude: Double,
) {
    LOW(0.18),
    NORMAL(0.40),
    HIGH(0.70),
}

/** The quick panel can slow down the historical velocity. Only advertised bounds allow speeding up. */
internal class OnvifPtz {
    private var allowed = emptyMap<PanSpeed, Operation>()
    var speed = PanSpeed.NORMAL
        private set
    val choices get() = allowed.keys.toList()
    val operation get() = allowed[speed]

    fun configure(
        limits: ByteArray?,
        simple: Boolean,
    ) {
        allowed =
            when {
                limits != null -> OnvifMediaCodec.velocities(limits)
                simple -> mapOf(PanSpeed.LOW to Operation.HOLD, PanSpeed.NORMAL to Operation.HOLD)
                else -> emptyMap()
            }
        speed = if (PanSpeed.NORMAL in allowed) PanSpeed.NORMAL else allowed.keys.firstOrNull() ?: PanSpeed.NORMAL
    }

    fun select(value: PanSpeed): Boolean {
        if (value !in allowed) return false
        speed = value
        return true
    }

    companion object {
        /** A second profile can be another bitrate. Only a shared source and motor permit automation. */
        fun singleSource(profiles: List<Profile>, selected: Profile): Boolean =
            selected in profiles && selected.sourceToken.isNotBlank() && selected.ptzConfig.isNotBlank() &&
                profiles.all {
                    it.sourceToken == selected.sourceToken &&
                        (it.ptzConfig.isEmpty() || it.ptzConfig == selected.ptzConfig)
                }

        /** A new assignment by the camera invalidates the displayed lens. Never infer a source from its index. */
        fun selectedProfile(
            profiles: List<Profile>,
            token: String,
            expected: String,
        ): Profile? =
            OnvifMediaCodec
                .controlProfile(profiles, token)
                ?.takeIf { expected.isEmpty() || it.sourceToken == expected }
    }
}

/** A new SetPreset has no PresetToken. Never use a pre-existing token or retry an uncertain write. */
internal object PtzBookmarks {
    const val NAME_LIMIT = 32
    private const val CAPACITY = 32

    fun hasRoom(presets: List<Preset>) = presets.size < CAPACITY

    fun canCreate(
        presets: List<Preset>,
        name: String,
    ): Boolean = hasRoom(presets) && validName(name) && presets.none { it.name.equals(name, ignoreCase = true) }

    fun validName(name: String): Boolean =
        name.isNotBlank() && name == name.trim() && name.length <= NAME_LIMIT && OnvifMediaCodec.token(name)

    fun create(
        name: String,
        read: () -> List<Preset>,
        write: (String) -> String,
    ): List<Preset> {
        val existing = read()
        if (!canCreate(existing, name)) throw IOException("Invalid or duplicate preset name")
        val created = write(name)
        val verified = read()
        val reused = existing.any { it.token == created }
        if (reused || verified.singleOrNull { it.token == created }?.name != name) {
            throw IOException("Preset not confirmed")
        }
        return verified
    }
}
