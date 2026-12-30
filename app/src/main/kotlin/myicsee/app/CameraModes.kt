package myicsee.app

import myicsee.app.camera.SavedCamera

/** One stable sort without changing camera identities or adding streams. */
internal fun orderCameras(saved: List<SavedCamera>, pin: String?): List<SavedCamera> {
    val index = saved.indexOfFirst { it.id == pin && !it.name.isNullOrBlank() }
    if (index <= 0) return saved
    return saved.toMutableList().apply { add(0, removeAt(index)) }
}
