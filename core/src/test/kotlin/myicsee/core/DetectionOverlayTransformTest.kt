package myicsee.core

private fun same(actual: NormalizedBox?, expected: NormalizedBox) {
    checkNotNull(actual)
    check(kotlin.math.abs(actual.left - expected.left) < 0.00001f)
    check(kotlin.math.abs(actual.top - expected.top) < 0.00001f)
    check(kotlin.math.abs(actual.right - expected.right) < 0.00001f)
    check(kotlin.math.abs(actual.bottom - expected.bottom) < 0.00001f)
}

fun main() {
    val frame = NormalizedBox(0f, .25f, 1f, .75f)
    val box = NormalizedBox(.1f, .2f, .4f, .6f)
    val transform = DetectionOverlayTransform(frame, 0, false)
    same(transform.toView(box), NormalizedBox(.1f, .35f, .4f, .55f))
    same(transform.toSource(NormalizedBox(.1f,.35f,.4f,.55f)), box)
    check(transform.toSource(NormalizedBox(0f,0f,1f,.2f)) == null)
    check(transform.toSource(NormalizedBox(0f,.2f,1f,.5f)) == null)
    check(transform.toView(NormalizedBox(Float.NaN,0f,1f,1f)) == null)
    val full = NormalizedBox(0f,0f,1f,1f)
    same(DetectionOverlayTransform(full,90,false).toView(box), NormalizedBox(.4f,.1f,.8f,.4f))
    same(DetectionOverlayTransform(full,180,false).toView(box), NormalizedBox(.6f,.4f,.9f,.8f))
    same(DetectionOverlayTransform(full,270,false).toView(box), NormalizedBox(.2f,.6f,.6f,.9f))
    same(DetectionOverlayTransform(full,90,true).toView(box), NormalizedBox(.2f,.1f,.6f,.4f))
    val frames = listOf(full, frame, NormalizedBox(.2f,0f,.8f,1f))
    for (rect in frames) for (rotation in listOf(0,90,180,270)) for (mirror in listOf(false,true)) {
        val mapping = DetectionOverlayTransform(rect,rotation,mirror)
        same(mapping.toView(full), rect)
        same(mapping.toSource(rect), full)
        same(mapping.toSource(checkNotNull(mapping.toView(box))), box)
    }
    check(runCatching { DetectionOverlayTransform(full,45,false) }.isFailure)
    check(runCatching { DetectionOverlayTransform(NormalizedBox(0f,0f,0f,1f),0,false) }.isFailure)
    println("Detection overlay geometry fixtures passed")
}
