package myicsee.core

/** UI routing only: ONVIF profile selection does not establish a DVRIP channel mapping. */
class ActiveLens {
    var index: Int = 0
        private set

    fun select(
        next: Int,
        dualVisible: Boolean,
    ): Boolean {
        if (!CardPreviewPolicy.validLens(next, dualVisible) || next == index) return false
        index = next
        return true
    }

    fun reset() {
        index = 0
    }

    fun allowsDeviceCommands(dualVisible: Boolean): Boolean = !dualVisible || index == 0
}
