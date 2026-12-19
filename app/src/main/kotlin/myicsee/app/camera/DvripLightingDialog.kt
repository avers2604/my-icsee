package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import myicsee.app.R
import java.io.IOException
import kotlin.concurrent.thread

/** Shared, foreground-only ownership of DVRIP dialogs, credentials and a single explicit task. */
internal abstract class DvripControlDialog(
    protected val activity: Activity,
    protected val camera: CameraProfile,
    private val title: Int,
    private val fallback: Int = R.string.camera_dvrip_failed,
) : AutoCloseable {
    // Deliberately not a data class. Never include credentials in a generated toString.
    protected class Login(
        val user: String,
        val password: String,
        val compatible: Boolean,
        val remember: Boolean = false,
    )

    @Volatile private var closed = false
    private var dialog: AlertDialog? = null
    private var fields: ControlFields? = null
    private var client: DvripLightingClient? = null
    protected val active get() = !closed && !activity.isFinishing && !activity.isDestroyed

    protected fun builder(): AlertDialog.Builder = AlertDialog.Builder(activity).setTitle(title)

    protected fun replace(next: AlertDialog): Button? {
        if (!active) return null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = next
        next.setOnDismissListener { close() }
        next.show()
        return next.getButton(AlertDialog.BUTTON_POSITIVE)
    }

    protected fun message(text: String) {
        replace(builder().setMessage(text).setPositiveButton(android.R.string.ok, null).create())
    }

    protected fun loginFields(
        form: LinearLayout,
        login: Login,
    ): CheckBox {
        fields?.clear()
        fields = ControlFields(activity, camera, login.user, login.password).also { form.addView(it) }
        return CheckBox(activity).apply {
            setText(R.string.dvrip_compat_mode)
            isChecked = login.compatible
        }
    }

    protected fun takeLogin(compatible: Boolean): Login? {
        val input = fields ?: return null
        if (!active || !input.ready()) return null
        val login = Login(input.user(), input.password(), compatible, input.remember())
        input.clear()
        fields = null
        return login
    }

    protected fun askForLogin(
        action: Int,
        onRead: (Login) -> Unit,
    ) {
        if (!active) return
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val login = CameraVault.controlLogin(activity, camera)
        val mode = loginFields(form, Login(login.user, login.password, false))
        form.addView(mode)
        val prompt =
            builder()
                .setMessage(activity.getString(R.string.camera_dvrip_consent, camera.host()))
                .setView(ScrollView(activity).apply { addView(form) })
                .setPositiveButton(action, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        val read = replace(prompt) ?: return
        DvripFeedback.form(form, camera.host(), read)
        read.setOnClickListener { takeLogin(mode.isChecked)?.let(onRead) }
    }

    protected fun <T> execute(
        name: String,
        login: Login,
        loading: Int = R.string.camera_dvrip_loading,
        request: (DvripLightingClient) -> T,
        success: (T) -> Unit,
    ) {
        if (!active || client != null) return
        replace(builder().setMessage(loading).setNegativeButton(android.R.string.cancel, null).create())
        val current = DvripLightingClient(activity, camera, login.compatible)
        client = current
        current.rememberOnSuccess(login.remember)
        thread(name = "MyICSee-$name") {
            try {
                if (closed) return@thread
                val result = cameraRequest { request(current) }
                complete(current) { success(result) }
            } catch (error: IOException) {
                val id = cameraError(error, fallback)
                complete(current) {
                    message(activity.getString(id))
                    if (id != R.string.channels_changed) DvripFeedback.failure(dialog, camera.host())
                }
            } finally {
                current.close()
            }
        }
    }

    private fun complete(
        owner: DvripLightingClient,
        applyResult: () -> Unit,
    ) {
        activity.runOnUiThread {
            if (client === owner) {
                client = null
                if (active) applyResult()
            }
        }
    }

    override fun close() {
        closed = true
        fields?.clear()
        fields = null
        client?.close()
        client = null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }
}

/** Explicit DVRIP read and confirmed single change. */
internal class DvripLightingDialog(
    activity: Activity,
    camera: CameraProfile,
) : DvripControlDialog(activity, camera, R.string.camera_dvrip) {
    fun show() {
        askForLogin(R.string.camera_dvrip_read) { login ->
            execute("dvrip-lighting", login, request = { it.inspect(login.user, login.password) }) {
                showResult(it, Login(login.user, login.password, login.compatible))
            }
        }
    }

    private fun showResult(
        result: DvripLightingStatus,
        login: Login,
    ) {
        val unknown = activity.getString(R.string.camera_dvrip_unknown)
        val expected = result.white
        var text =
            activity.getString(
                R.string.camera_dvrip_result,
                expected ?: unknown,
                result.dayNight ?: unknown,
                result.legacy ?: unknown,
            )
        if (!result.paramRead || !result.paramExRead) text += "\n" + activity.getString(R.string.camera_dvrip_partial)
        val target = DvripWhiteLight.opposite(expected)
        if (target == null || expected == null) return message(text)
        val button = if (target == "Open") R.string.camera_white_on else R.string.camera_white_off
        val summary =
            builder()
                .setMessage(text)
                .setPositiveButton(button, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        replace(summary)?.setOnClickListener { confirmWhite(login, expected, target) }
    }

    private fun confirmWhite(
        login: Login,
        expected: String,
        target: String,
    ) {
        val confirmation =
            builder()
                .setMessage(activity.getString(R.string.camera_white_confirm, expected, target))
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        replace(confirmation)?.setOnClickListener {
            execute("dvrip-white", login, R.string.camera_white_changing, {
                it.setWhite(login.user, login.password, expected, target)
            }) { outcome ->
                val result =
                    when (outcome) {
                        DvripLightingClient.Change.VERIFIED -> R.string.camera_white_verified
                        DvripLightingClient.Change.NOT_SENT -> R.string.camera_white_not_sent
                        DvripLightingClient.Change.UNCERTAIN -> R.string.camera_white_uncertain
                    }
                message(activity.getString(result))
            }
        }
    }
}
