package myicsee.core

/** Layout decisions only; changing orientation does not create another player. */
object PreviewLayoutPolicy {
    @JvmStatic fun sideBySide(widthDp:Int,heightDp:Int):Boolean = heightDp>0 && widthDp>=480 && widthDp>heightDp
    @JvmStatic fun controls(focus:Boolean,pip:Boolean):Boolean = !focus && !pip
    @JvmStatic fun immersive(focus:Boolean,pip:Boolean,resumed:Boolean):Boolean = focus && !pip && resumed
    /** One rendered foreground source; never enter while a PiP transition is pending. */
    @JvmStatic fun canEnterPip(mode: Int, dual: Boolean, foreground: Boolean, ready: Boolean, transition: Boolean): Boolean =
        mode == 1 && !dual && foreground && ready && !transition
}
