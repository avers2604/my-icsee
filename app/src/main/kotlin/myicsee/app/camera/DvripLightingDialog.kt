package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import myicsee.app.camera.DvripLightSession.Action
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal fun Activity.sessionPrompt(text: String) =
    text + "\n\n" + getString(R.string.session_choose, DvripDecision.SECONDS)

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
        val unreadable: Boolean = false,
    )

    @Volatile private var closed = false
    private var dialog: AlertDialog? = null
    private var fields: ControlFields? = null
    private var editLogin: (() -> Unit)? = null
    private var client: DvripLightingClient? = null
    private val pending = AtomicReference<DvripDecision<*>?>()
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
        val input = ControlFields(activity, camera, login.user, login.password)
        input.protectControl(login.unreadable, confirmGuest = true, forLight = title == R.string.control30_light)
        fields = input
        form.addView(input)
        return CheckBox(activity).apply {
            setText(R.string.dvrip_compat_mode)
            isChecked = login.compatible
            input.onReset { isChecked = false }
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

    protected val savedLogin: Login get() {
        val access = CameraVault.controlAccess(activity, camera)
        return Login(access.profile.user, access.profile.password, access.compatible, unreadable = access.unreadable)
    }

    protected fun askForLogin(
        action: Int,
        onRead: (Login) -> Unit,
    ) {
        if (!active) return
        editLogin = { askForLogin(action, onRead) }
        val initial = savedLogin
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset / 2, inset, inset / 2)
            addView(TextView(activity).apply { text = activity.getString(R.string.camera_dvrip_consent, camera.host()) })
        }
        val mode = loginFields(form, initial)
        form.addView(mode)
        val prompt =
            builder()
                .setView(ScrollView(activity).apply { addView(form) })
                .setPositiveButton(action, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        val read = replace(prompt) ?: return
        DvripFeedback.form(form, camera.host(), read)
        read.setOnClickListener {
            if (read.isEnabled && dialog === prompt) takeLogin(mode.isChecked)?.let(onRead)
        }
    }

    /** Always reopen the editor, never replay a failed command or carry a failed secret over. */
    private fun denied(id: Int) {
        val edit = editLogin ?: return message(activity.getString(id))
        val prompt = builder().setTitle(R.string.control30_title)
            .setMessage(id)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.control30_edit, null)
            .create()
        replace(prompt)?.setOnClickListener { if (active && dialog === prompt) edit() }
    }

    /** Called only by the authenticated worker. The UI returns a typed choice or closes the session. */
    protected fun <T : Any> decide(
        checkNetwork: () -> Unit,
        progress: Int,
        show: ((T) -> Unit) -> Unit,
    ): T {
        val choice = DvripDecision<T>()
        check(pending.compareAndSet(null, choice))
        try {
            if (closed) throw DvripDecision.Expired()
            activity.runOnUiThread {
                if (active && pending.get() === choice) {
                    show { value ->
                        if (active && choice.send(value)) {
                            val waiting = builder().setMessage(progress)
                            replace(waiting.setNegativeButton(android.R.string.cancel, null).create())
                        }
                    }
                }
            }
            return choice.await(checkNetwork)
        } finally {
            pending.compareAndSet(choice, null)
            choice.close()
        }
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
            } catch (_: DvripDecision.Expired) {
                complete(current) { message(activity.getString(R.string.session_expired)) }
            } catch (error: IOException) {
                val id = cameraError(error, fallback)
                complete(current) {
                    if (error is DvripLightingClient.LoginDenied) denied(id) else message(activity.getString(id))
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
        editLogin = null
        pending.getAndSet(null)?.close()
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
) : DvripControlDialog(activity, camera, R.string.control30_light) {
    fun show() {
        askForLogin(R.string.control30_read) { login ->
            execute("dvrip-lighting", login, request = { client ->
                client.lighting(login.user, login.password) { status, check ->
                    decide(check, R.string.camera_white_changing) { showOptions(status, it) }
                }
            }, success = ::finishLight)
        }
    }

    private fun finishLight(result: DvripLightSession.Result) {
        if (result.outcome == null) {
            val reason = if (result.ambiguous) R.string.session_light_channels else R.string.light22_read_only
            val note = activity.getString(reason)
            val read = builder().setTitle(lightTitle())
                .setMessage("$note\n\n" + modeSummary(result.status))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.light22_details) { _, _ -> message(details(result.status)) }
            replace(read.create())
            return
        }
        val verified =
            when {
                result.action == Action.MODE -> R.string.camera_white_verified
                result.status.quickWhite == true -> R.string.quick_light_now_off
                else -> R.string.quick_light_now_on
            }
        showOutcome(result.outcome, verified)
    }

    private fun showOptions(
        result: DvripLightingStatus,
        submit: (Action) -> Unit,
    ) {
        val enabled = result.quickWhite ?: return showModes(result, submit)
        val state = if (enabled) R.string.quick_light_enabled else R.string.quick_light_disabled
        val action = if (enabled) R.string.quick_light_off else R.string.quick_light_on
        val summary =
            builder()
                .setTitle(lightTitle())
                .setMessage(activity.sessionPrompt(activity.getString(state)))
                .setNeutralButton(R.string.quick_light_modes) { _, _ -> showModes(result, submit) }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(action, null)
                .create()
        replace(summary)?.setOnClickListener { submit(Action.QUICK) }
    }

    private fun lightTitle() = activity.getString(R.string.light22_title, camera.name)

    private fun label(value: String?) = activity.getString(
        when (value) {
            "Open" -> R.string.light22_open
            "Close" -> R.string.light22_close
            else -> R.string.light22_other
        },
    )

    private fun modeSummary(result: DvripLightingStatus) =
        activity.getString(R.string.light22_mode, label(result.white))

    private fun details(result: DvripLightingStatus): String {
        val unknown = activity.getString(R.string.camera_dvrip_unknown)
        var text =
            activity.getString(
                R.string.camera_dvrip_result,
                result.white ?: unknown,
                result.dayNight ?: unknown,
                result.legacy ?: unknown,
            )
        if (!result.paramRead || !result.paramExRead) text += "\n" + activity.getString(R.string.camera_dvrip_partial)
        return text
    }

    private fun showModes(
        result: DvripLightingStatus,
        submit: (Action) -> Unit,
    ) {
        val expected = result.white
        val target = DvripWhiteLight.opposite(expected)
        val summary =
            builder()
                .setTitle(lightTitle())
                .setMessage(activity.sessionPrompt(modeSummary(result)))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.light22_details) { _, _ ->
                    val info = builder().setTitle(lightTitle()).setMessage(activity.sessionPrompt(details(result)))
                        .setPositiveButton(R.string.quick_light_modes) { _, _ -> showModes(result, submit) }
                        .setNegativeButton(android.R.string.cancel, null)
                    replace(info.create())
                }
        if (result.quickWhite != null) {
            summary.setMessage(activity.sessionPrompt(modeSummary(result) + "\n\n" + details(result)))
            summary.setNeutralButton(R.string.quick_light_title) { _, _ -> showOptions(result, submit) }
        }
        if (target == null || expected == null) {
            replace(summary.create())
            return
        }
        val dialog = summary.setPositiveButton(R.string.quick_light_change_mode, null).create()
        replace(dialog)?.setOnClickListener {
            val button = if (target == "Open") R.string.camera_white_on else R.string.camera_white_off
            val confirmation =
                builder()
                    .setTitle(lightTitle())
                    .setMessage(activity.getString(R.string.light22_confirm, label(expected), label(target)))
                    .setPositiveButton(button, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create()
            replace(confirmation)?.setOnClickListener { submit(Action.MODE) }
        }
    }

    private fun showOutcome(
        outcome: DvripLightingClient.Change,
        verified: Int,
    ) {
        val result =
            when (outcome) {
                DvripLightingClient.Change.VERIFIED -> verified
                DvripLightingClient.Change.NOT_SENT -> R.string.camera_white_not_sent
                DvripLightingClient.Change.UNCERTAIN -> R.string.camera_white_uncertain
            }
        message(activity.getString(result))
    }
}
