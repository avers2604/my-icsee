package myicsee.app.camera

import android.content.Context
import android.content.Intent
import myicsee.core.AlarmEvent
import myicsee.core.ObservationPolicy
import java.time.ZoneId

/** Private launch target. No address, login, name, or camera-supplied text is put in the intent. */
internal object EventArchiveLink {
    const val SECOND_OF_DAY = "archive_second_of_day"

    fun intent(
        context: Context,
        id: String,
        event: AlarmEvent,
    ): Intent? {
        val start = ObservationPolicy.archiveStart(event.receivedAtMs, ZoneId.systemDefault()) ?: return null
        return Intent(context, CameraPreviewActivity::class.java)
            .putExtra(CameraPreviewActivity.EXTRA_ID, id)
            .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY, start.toLocalDate().toEpochDay())
            .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_CHANNEL, event.channel ?: -1)
            .putExtra(SECOND_OF_DAY, start.toLocalTime().toSecondOfDay())
    }
}
