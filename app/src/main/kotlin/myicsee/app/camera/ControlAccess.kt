package myicsee.app.camera

/**
 * One encrypted record per camera, separate from the video profile. The name in a private
 * control record is a format tag, never the camera title. "Control" is the original format.
 * Reusing the video login must not leave a second copy of its password after an edit.
 */
internal class ControlAccess private constructor(
    val profile: CameraProfile,
    val compatible: Boolean,
) {
    companion object {
        private const val CLASSIC = "Control"
        private const val COMPATIBLE = "Control.XM"
        private const val FOLLOW_VIDEO = "Control.XM.Video"

        fun record(
            camera: CameraProfile,
            user: String,
            password: String,
            compatible: Boolean,
        ): CameraProfile? {
            val same = camera.user == user && camera.password == password
            val tag =
                when {
                    !compatible -> CLASSIC
                    same -> FOLLOW_VIDEO
                    else -> COMPATIBLE
                }
            return CameraProfile.of(
                camera.id,
                tag,
                "rtsp://${camera.host()}/",
                if (tag == FOLLOW_VIDEO) "" else user,
                if (tag == FOLLOW_VIDEO) "" else password,
            )
        }

        fun restore(
            camera: CameraProfile,
            record: CameraProfile?,
        ): ControlAccess {
            val saved = record?.takeIf { it.id == camera.id && it.host() == camera.host() }
            return when (saved?.name) {
                CLASSIC -> ControlAccess(saved, false)
                COMPATIBLE -> ControlAccess(saved, true)
                FOLLOW_VIDEO -> ControlAccess(camera, true)
                else -> ControlAccess(camera, false)
            }
        }
    }
}
