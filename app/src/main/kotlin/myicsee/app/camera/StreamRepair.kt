package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import java.net.URI

/** Keep the approved peer and port fixed. Use only a user-selected path or the original ONVIF URI. */
internal object StreamRepair {
    private const val MAX_PATH = 480
    private const val MAX_LOGIN = 128
    const val FORM_PADDING = 18

    fun path(camera: CameraProfile): String? = ManualConnection.stream(camera.endpoint)?.let { URI.create(it).rawPath }

    fun candidate(
        original: CameraProfile,
        path: String,
        user: String,
        password: String,
    ): CameraProfile? {
        val address = address(original, path) ?: return null
        val test =
            CameraProfile
                .of(original.id, original.name, address, user, password)
                ?.takeIf { CameraStreamPolicy.playbackUri(it) != null } ?: return null
        return if (original.hasOnvif()) test.withOnvif(original.deviceService, original.profileToken) else test
    }

    private fun address(
        original: CameraProfile,
        path: String,
    ): String? {
        if (original.hasOnvif()) return original.endpoint
        if (!path.startsWith('/') || path.length > MAX_PATH) return null
        val uri = URI.create(original.endpoint)
        return ManualConnection.stream("rtsp://${uri.rawAuthority}$path")
    }

    /** Recheck a deleted or concurrently edited camera before committing a verified stream. */
    fun save(
        context: Context,
        owner: CameraProfile,
        stream: CameraProfile,
        index: Int,
    ): CameraProfile? =
        synchronized(CameraVault::class.java) {
            val vault = CameraVault(context)
            val latest = vault.read(owner.id)?.takeIf { sameSource(owner, it) } ?: return@synchronized null
            RecoveredProfile.merge(latest, stream, index)?.takeIf(vault::save)
        }

    private fun sameSource(
        a: CameraProfile,
        b: CameraProfile,
    ): Boolean =
        listOf(
            a.endpoint,
            a.profileToken,
            a.deviceService,
            a.user,
            a.password,
            a.firstSource,
            a.secondSource,
            a.secondEndpoint,
            a.secondToken,
        ) ==
            listOf(
                b.endpoint,
                b.profileToken,
                b.deviceService,
                b.user,
                b.password,
                b.firstSource,
                b.secondSource,
                b.secondEndpoint,
                b.secondToken,
            )

    fun field(
        host: Activity,
        hintId: Int,
        secret: Boolean,
    ): EditText =
        EditText(host).apply {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            inputType = InputType.TYPE_CLASS_TEXT or
                if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(if (hintId == R.string.repair_path) MAX_PATH else MAX_LOGIN))
            setHint(hintId)
            setSingleLine()
        }
}

/** No socket is created until the viewer confirms the edited profile. No passwords in view state. */
internal class StreamEditor(
    private val host: Activity,
    private val current: CameraProfile,
    private val open: (CameraProfile) -> Unit,
) : AutoCloseable {
    private val path = StreamRepair.field(host, R.string.repair_path, false)
    private val user = StreamRepair.field(host, R.string.camera_user, false)
    private val password = StreamRepair.field(host, R.string.camera_password, true)
    private val change = CheckBox(host)
    private val form = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val notice = TextView(host)
    private var dialog: AlertDialog? = null

    fun show() {
        val gap = LiveLayout.dp(host, StreamRepair.FORM_PADDING)
        form.setPadding(gap, 0, gap, 0)
        if (!current.hasOnvif()) addPaths()
        change.setText(R.string.repair_change_login)
        change.isChecked = current.hasOnvif()
        change.isEnabled = !current.hasOnvif()
        form.addView(change)
        form.addView(user)
        form.addView(password)
        credentials(change.isChecked)
        change.setOnCheckedChangeListener { _, checked -> credentials(checked) }
        notice.setText(R.string.repair_hint)
        form.addView(notice)
        val live =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.repair_edit)
                .setView(ScrollView(host).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.repair_try, null)
                .create()
        dialog = live
        live.setOnDismissListener { close() }
        live.show()
        live.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { test() }
    }

    private fun credentials(enabled: Boolean) {
        user.visible(enabled)
        password.visible(enabled)
        if (!enabled) {
            user.text.clear()
            password.text.clear()
        }
    }

    private fun addPaths() {
        form.addView(
            TextView(host).apply {
                text = host.getString(R.string.repair_endpoint, current.host(), current.port())
            },
        )
        path.setText(StreamRepair.path(current).orEmpty())
        form.addView(path)
        val row = LinearLayout(host)
        for (item in listOf("/1", "/2")) {
            row.addView(
                Button(host).apply {
                    text = item
                    setOnClickListener { path.setText(item) }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        form.addView(row)
        form.addView(TextView(host).apply { setText(R.string.repair_paths_note) })
    }

    private fun test() {
        val login = if (change.isChecked) user.text.toString() else current.user
        val secret = if (change.isChecked) password.text.toString() else current.password
        val next = StreamRepair.candidate(current, path.text.toString().trim(), login, secret)
        if (next == null) {
            notice.setText(R.string.repair_invalid)
        } else {
            close()
            open(next)
        }
    }

    override fun close() {
        val old = dialog
        dialog = null
        old?.setOnDismissListener(null)
        old?.dismiss()
        user.text.clear()
        password.text.clear()
    }
}
