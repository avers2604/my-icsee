package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.net.Network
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
    private val expectedNetwork: Network,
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
                        expectedNetwork = expectedNetwork,
                        cameraId = anchor.id,
                    )
                client = connection
                if (closed) {
                    connection.close()
                    return@thread
                }
                val choices = availableProfiles(connection.profiles(), anchor.profileToken, expectedSource)
                display { choose(connection, choices) }
            } catch (failure: IOException) {
                client?.close()
                message(qualityError(failure, R.string.quality_unknown))
            } catch (_: SecurityException) {
                client?.close()
                message(R.string.onvif_connect)
            }
        }
    }

    private fun choose(
        connection: OnvifMediaClient,
        choices: List<Profile>,
    ) {
        if (choices.isEmpty()) {
            connection.close()
            message(R.string.quality_unknown)
            return
        }
        val labels =
            choices
                .map { choice ->
                    val summary = "${choice.name} · ${choice.width} × ${choice.height} · ${choice.encoding}"
                    if (choice.token == current.profileToken) {
                        activity.getString(R.string.repair_renew, summary)
                    } else {
                        summary
                    }
                }.toTypedArray()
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
        loading()
        thread(name = "MyICSee-quality-uri") {
            try {
                if (closed) return@thread
                val uri = connection.stream(choice)
                val playback = CameraProfile.of(anchor.id, anchor.name, uri, anchor.user, anchor.password)
                if (playback == null || playback.host() != anchor.host()) {
                    throw IOException("Unchanged or invalid endpoint")
                }
                val resolved =
                    playback.withOnvif(anchor.deviceService, choice.token)
                        ?: throw IOException("Invalid profile")
                display {
                    close()
                    selection.selected(resolved)
                }
            } catch (failure: IOException) {
                message(qualityError(failure, R.string.quality_failed))
            } catch (_: SecurityException) {
                message(R.string.onvif_connect)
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

private fun qualityError(
    failure: Exception,
    @StringRes fallback: Int,
): Int =
    when (failure) {
        is CameraAccessDenied -> R.string.repair_denied
        is OnvifFailure -> failure.messageRes
        is DiscoveryFailure -> failure.messageRes
        else -> fallback
    }

internal fun availableProfiles(
    profiles: List<Profile>,
    token: String,
    expectedSource: String,
): List<Profile> {
    val original =
        profiles.singleOrNull { it.token == token }
            ?: throw IOException("Missing or duplicate profile")
    if (expectedSource.isNotEmpty() && expectedSource != original.sourceToken) {
        throw IOException("Changed video source")
    }
    // With no source identity only refresh the original profile, never guess a different lens.
    if (original.sourceToken.isEmpty()) return listOf(original)
    val unique = profiles.groupingBy { it.token }.eachCount()
    return profiles
        .filter {
            it === original ||
                (
                    unique[it.token] == 1 &&
                        QualityProfiles.eligible(
                            original.sourceToken,
                            it.sourceToken,
                            it.token,
                            it.encoding,
                            FrameSize(it.width, it.height),
                        )
                )
        }.sortedWith(compareBy({ it.encoding != "H264" }, Profile::pixels, Profile::name))
}
