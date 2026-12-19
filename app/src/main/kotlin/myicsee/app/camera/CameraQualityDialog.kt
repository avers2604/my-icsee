package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import androidx.annotation.StringRes
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Profile
import myicsee.core.FrameSize
import myicsee.core.QualityProfiles
import java.io.IOException
import kotlin.concurrent.thread

/** Select another ONVIF profile on the current video source without changing the encoder. */
internal class CameraQualityDialog(
    private val activity: Activity,
    private val anchor: CameraProfile,
    private val current: CameraProfile,
    private val expectedSource: String,
    private val selection: Selection,
) : AutoCloseable {
    fun interface Selection {
        fun selected(playback: CameraProfile)
    }

    @Volatile private var client: OnvifMediaClient? = null

    @Volatile private var closed = false
    private var dialog: AlertDialog? = null

    private fun replace(next: AlertDialog) {
        if (closed) return
        dismiss()
        dialog = next
        next.setOnDismissListener { close() }
        next.show()
    }

    private fun dismiss() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    private fun builder() = AlertDialog.Builder(activity).setTitle(R.string.quality_title)

    private fun loading() {
        replace(
            builder().setMessage(R.string.quality_loading).setNegativeButton(android.R.string.cancel, null).create(),
        )
    }

    private fun display(block: () -> Unit) {
        activity.runOnUiThread {
            if (!closed && !activity.isFinishing) block()
        }
    }

    private fun message(
        @StringRes id: Int,
    ) = display {
        replace(builder().setMessage(id).setPositiveButton(android.R.string.ok, null).create())
    }

    fun show() {
        if (closed) return
        loading()
        thread(name = "MyICSee-quality-profiles") {
            try {
                if (closed) return@thread
                val connection =
                    OnvifMediaClient(
                        activity,
                        OnvifDiscovery.Result(anchor.host(), anchor.deviceService),
                        anchor.user,
                        anchor.password,
                    )
                client = connection
                if (closed) {
                    connection.close()
                    return@thread
                }
                val choices = availableProfiles(connection.profiles(), anchor.profileToken, expectedSource)
                display { choose(connection, choices) }
            } catch (_: Exception) {
                message(R.string.quality_unknown)
            }
        }
    }

    private fun choose(
        connection: OnvifMediaClient,
        choices: List<Profile>,
    ) {
        if (choices.isEmpty()) {
            message(R.string.quality_unknown)
            return
        }
        val labels = choices.map { "${it.name} · ${it.width} × ${it.height} · ${it.encoding}" }.toTypedArray()
        val active = choices.indexOfFirst { it.token == current.profileToken }
        val options =
            builder().setSingleChoiceItems(labels, active) { _, index ->
                if (!closed) resolve(connection, choices[index])
            }
        replace(options.setNegativeButton(android.R.string.cancel, null).create())
    }

    private fun resolve(
        connection: OnvifMediaClient,
        choice: Profile,
    ) {
        if (current.profileToken == choice.token) {
            close()
            return
        }
        loading()
        thread(name = "MyICSee-quality-uri") {
            try {
                if (closed) return@thread
                val uri = connection.stream(choice)
                val playback = CameraProfile.of(anchor.id, anchor.name, uri, anchor.user, anchor.password)
                if (playback == null || playback.host() != anchor.host() || uri == current.endpoint) {
                    throw IOException("Unchanged or invalid endpoint")
                }
                val resolved =
                    playback.withOnvif(anchor.deviceService, choice.token)
                        ?: throw IOException("Invalid profile")
                display {
                    close()
                    selection.selected(resolved)
                }
            } catch (_: Exception) {
                message(R.string.quality_failed)
            } finally {
                connection.close()
            }
        }
    }

    override fun close() {
        closed = true
        client?.close()
        client = null
        dismiss()
    }
}

private fun availableProfiles(
    profiles: List<Profile>,
    token: String,
    expectedSource: String,
): List<Profile> {
    val original =
        profiles.singleOrNull { it.token == token }
            ?: throw IOException("Missing or duplicate profile")
    if (original.sourceToken.isEmpty() || (expectedSource.isNotEmpty() && expectedSource != original.sourceToken)) {
        throw IOException("Unknown or changed video source")
    }
    return profiles
        .filter {
            QualityProfiles.eligible(
                original.sourceToken,
                it.sourceToken,
                it.token,
                it.encoding,
                FrameSize(it.width, it.height),
            )
        }.sortedWith(compareBy(Profile::pixels, Profile::encoding, Profile::name))
}
