package myicsee.app.camera

/** A destination, never a request to move, record, transmit or change a setting. */
internal enum class CameraCommand {
    CONFIGURE, CONNECTION, PAN, ARCHIVE, LIGHT, TALK, VIDEO, EVENTS;

    companion object {
        fun quick(archive: Boolean, tool: CameraShortcut?): CameraCommand? = when {
            archive -> ARCHIVE
            tool == CameraShortcut.PAN -> PAN
            tool == CameraShortcut.LIGHT -> LIGHT
            else -> null
        }
    }
}

/** The receipt time is a suggestion. The app must not infer the recorder channel. */
internal data class ArchiveCue(val at: java.time.LocalDateTime, val channel: Int) {
    companion object {
        fun from(day: Long, second: Int?, channel: Int?): ArchiveCue? {
            if (channel == null || channel !in 0 until CloudLink.CHANNELS || second == null || second !in 0..86399) return null
            if (day !in 0..java.time.LocalDate.of(9999, 12, 31).toEpochDay()) return null
            return ArchiveCue(java.time.LocalDate.ofEpochDay(day).atStartOfDay().plusSeconds(second.toLong()), channel)
        }
    }
}
