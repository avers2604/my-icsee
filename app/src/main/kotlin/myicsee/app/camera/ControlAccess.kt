package myicsee.app.camera

import android.content.Context
import myicsee.app.R

/**
 * One encrypted record per camera, separate from the video profile. The name in a private
 * control record is a format tag, never the camera title. "Control" is the original format.
 * Reusing the video login must not leave a second copy of its password after an edit.
 */
internal class ControlAccess private constructor(
    val profile: CameraProfile,
    val compatible: Boolean,
    val unreadable: Boolean = false,
) {
    /** Local configuration only. A selected login is not evidence that the camera accepted it. */
    fun description(context: Context, camera: CameraProfile, classicOnly: Boolean = false): String {
        if (unreadable) return context.getString(R.string.control30_unreadable)
        val label = when {
            profile.user.isEmpty() -> R.string.access23_guest
            profile === camera -> R.string.access23_video
            else -> R.string.access23_separate
        }
        val mode = if (compatible && !classicOnly) R.string.access23_compat else R.string.access23_classic
        return context.getString(R.string.access23_summary, context.getString(mode), context.getString(label))
    }

    companion object {
        private const val CLASSIC = "Control"
        private const val COMPATIBLE = "Control.XM"
        private const val FOLLOW_VIDEO = "Control.XM.Video"

        /** A missing login may follow video. A broken or mismatched one requires an explicit edit. */
        fun stored(camera: CameraProfile, present: Boolean, entry: CameraProfile?): ControlAccess {
            if (!present) return restore(camera, null)
            val access = restore(camera, entry)
            if (access.profile !== camera || access.compatible) return access
            val empty = checkNotNull(record(camera, "", "", false))
            return ControlAccess(empty, false, unreadable = true)
        }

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
