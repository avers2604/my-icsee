package myicsee.core

/** Untrusted dimensions, validated by the consumer before allocation or sampling. */
data class FrameSize(
    val width: Int,
    val height: Int,
)

data class PixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class DecoderTarget(
    val rotation: Int,
    val size: FrameSize,
)

class DetectorSpec(
    val width: Int,
    val height: Int,
    val capacity: Int,
    val labels: Map<Int, String>,
)

/** Borrowed only for synchronous conversion. Never retain the planes in a queued job. */
class YuvInput(
    val transform: InferenceFrameTransform,
    val y: Yuv420Plane,
    val u: Yuv420Plane,
    val v: Yuv420Plane,
    val color: YuvColor,
)

data class FrameReceipt(
    val epoch: Long,
    val receivedMs: Long,
)
