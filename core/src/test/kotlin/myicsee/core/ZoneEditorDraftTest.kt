package myicsee.core

fun main() {
    val initial = DetectionZones(listOf(NormalizedBox(.1f,.1f,.3f,.3f)))
    val draft = ZoneEditorDraft(initial)
    check(draft.boxes(ZoneKind.INCLUDE).size == 1)
    check(draft.add(ZoneKind.EXCLUDE,.8f,.9f,.4f,.5f))
    check(draft.boxes(ZoneKind.EXCLUDE).single() == NormalizedBox(.4f,.5f,.8f,.9f))
    check(!draft.add(ZoneKind.EXCLUDE,Float.NaN,0f,1f,1f))
    check(!draft.add(ZoneKind.EXCLUDE,-.1f,0f,1f,1f))
    check(!draft.add(ZoneKind.EXCLUDE,0f,0f,.01f,1f))
    repeat(7) { check(draft.add(ZoneKind.EXCLUDE,0f,0f,1f,1f)) }
    check(!draft.add(ZoneKind.EXCLUDE,0f,0f,1f,1f))
    check(draft.removeLast(ZoneKind.EXCLUDE))
    check(draft.boxes(ZoneKind.EXCLUDE).size == 7)
    check(draft.removeLast(ZoneKind.INCLUDE))
    check(!draft.removeLast(ZoneKind.INCLUDE))
    check(initial.boxes(ZoneKind.INCLUDE).size == 1)
    val snapshot = draft.snapshot()
    draft.clear()
    check(snapshot.boxes(ZoneKind.EXCLUDE).size == 7)
    check(draft.snapshot().encode().size == 3)
    println("Zone editor draft fixtures passed")
}
