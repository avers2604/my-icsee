package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val CHANNEL_LIMIT = 64
private const val VERTICAL = 1
private const val HORIZONTAL = 2
private const val BOTH = 3
private const val NORMAL_STEP = 3
private const val HIGH_STEP = 6

internal enum class XmPtzSpeed(
    val step: Int,
) {
    LOW(1),
    NORMAL(NORMAL_STEP),
    HIGH(HIGH_STEP),
}

/** A PTZ motor belongs to the device. Its number never comes from a selected window or video token. */
internal data class XmPtzMotor(
    val channel: Int,
    val axes: Axes,
    val source: Source,
) {
    enum class Axes { VERTICAL_ONLY, HORIZONTAL_ONLY, BOTH_AXES, UNKNOWN }

    enum class Source { ABILITY, CHANNELS, LEGACY }

    init {
        require(channel in 0 until CHANNEL_LIMIT)
        require(source != Source.LEGACY || channel == 0)
    }

    fun allows(direction: Direction) =
        when (direction) {
            Direction.UP, Direction.DOWN -> axes != Axes.HORIZONTAL_ONLY
            Direction.LEFT, Direction.RIGHT -> axes != Axes.VERTICAL_ONLY
        }

    companion object {
        val DEFAULT = XmPtzMotor(0, Axes.UNKNOWN, Source.LEGACY)
    }
}

internal data class XmPtzCommand(
    val motor: XmPtzMotor = XmPtzMotor.DEFAULT,
    val speed: XmPtzSpeed = XmPtzSpeed.NORMAL,
)

/** Only advertised or explicitly multi-view capabilities are queried. No exploratory move or write. */
internal object XmPtzRouting {
    class Unknown : IOException("No verified PTZ channel")

    enum class Query(
        val key: String,
        val request: Int,
    ) {
        SYSTEM("SystemFunction", DvripLightingWire.ABILITY),
        MOTOR("PtzAbility", DvripLightingWire.ABILITY),
        CHANNELS("ChannelSystemFunction", DvripLightingWire.CHANNEL_ABILITY),
    }

    data class Plan(
        val motors: List<XmPtzMotor>,
        val nextSequence: Int,
    )

    fun resolve(
        dual: Boolean,
        read: (Int, Query) -> Any?,
    ): Plan {
        var next = 1
        val system = read(next++, Query.SYSTEM) as? JSONObject
        val other = system?.optJSONObject("OtherFunction")
        val split = dual || other.multiChannel()
        val byMotor = other.flag("GetPtzAbility")
        if (byMotor) {
            val value = read(next++, Query.MOTOR)
            if (value != null) return Plan(motors(value), next)
        }
        val candidates =
            if (split || byMotor || other.flag("ChannelSystemFunction")) {
                channels(read(next++, Query.CHANNELS), other.axes())
            } else {
                listOf(XmPtzMotor.DEFAULT.copy(axes = other.axes()))
            }
        return Plan(candidates, next)
    }

    private fun JSONObject?.flag(key: String) =
        when (this?.opt(key)) {
            1, 1L, true, "1", "0x00000001" -> true
            else -> false
        }

    private fun JSONObject?.multiChannel() =
        flag("MultiChnSplitWindows") ||
            flag("SupportGunBallTwoSensorCamera") ||
            flag("SupportMultiLensLinkageSplitScreen") ||
            flag("MultiLensTwoSensor") ||
            flag("MultiLensThreeSensor") ||
            flag("MultiChannel")

    private fun JSONObject?.axes(): XmPtzMotor.Axes {
        val horizontal = flag("SupportPTZDirectionHorizontalControl")
        val vertical = flag("SupportPTZDirectionVerticalControl")
        return when {
            horizontal && vertical -> XmPtzMotor.Axes.BOTH_AXES
            horizontal -> XmPtzMotor.Axes.HORIZONTAL_ONLY
            vertical -> XmPtzMotor.Axes.VERTICAL_ONLY
            else -> XmPtzMotor.Axes.UNKNOWN
        }
    }

    private fun channels(
        raw: Any?,
        axes: XmPtzMotor.Axes,
    ): List<XmPtzMotor> {
        val flags = (raw as? JSONObject)?.optJSONArray("SupportPTZDirectionControl") ?: throw Unknown()
        if (flags.length() !in 1..CHANNEL_LIMIT) throw Unknown()
        return (0 until flags.length())
            .mapNotNull { channel ->
                when (flags.opt(channel)) {
                    1, true -> XmPtzMotor(channel, axes, XmPtzMotor.Source.CHANNELS)
                    0, false -> null
                    else -> throw Unknown()
                }
            }.ifEmpty { throw Unknown() }
    }

    private fun motors(value: Any): List<XmPtzMotor> {
        val items =
            when (value) {
                is JSONObject -> listOf(value)
                is JSONArray -> motorObjects(value)
                else -> throw Unknown()
            }
        val candidates = items.mapNotNull(::motor).distinct()
        if (candidates.isEmpty() || candidates.distinctBy { it.channel }.size != candidates.size) throw Unknown()
        return candidates
    }

    private fun motorObjects(values: JSONArray): List<JSONObject> {
        if (values.length() !in 1..CHANNEL_LIMIT) throw Unknown()
        return List(values.length()) { values.optJSONObject(it) ?: throw Unknown() }
    }

    private fun motor(item: JSONObject): XmPtzMotor? {
        val axes =
            when (item.opt("Direction")) {
                0 -> return null
                VERTICAL -> XmPtzMotor.Axes.VERTICAL_ONLY
                HORIZONTAL -> XmPtzMotor.Axes.HORIZONTAL_ONLY
                BOTH -> XmPtzMotor.Axes.BOTH_AXES
                else -> throw Unknown()
            }
        val channel = item.opt("PtzChannel")
        if (channel !is Int || channel !in 0 until CHANNEL_LIMIT) throw Unknown()
        return XmPtzMotor(channel, axes, XmPtzMotor.Source.ABILITY)
    }
}
