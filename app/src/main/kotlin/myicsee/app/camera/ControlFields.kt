package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import myicsee.app.R

private const val FIELD_LENGTH = 128

/** A user starts one guest or named request. Never substitute a guessed account. */
@SuppressLint("ViewConstructor") // Created only in code with the selected camera.
internal class ControlFields(
    context: Context,
    private val camera: CameraProfile,
    user: String,
    password: String,
) : LinearLayout(context) {
    constructor(context: Context, camera: CameraProfile, initial: CameraProfile) :
        this(context, camera, initial.user, initial.password)

    private var reset: (() -> Unit)? = null
    private var review: CheckBox? = null
    private var checkGuest = false
    private var mustReview = false
    private var videoHint: TextView? = null
    private val toggle = Button(context).apply { setAllCaps(false) }
    private val details = LinearLayout(context).apply { orientation = VERTICAL }
    private val login = field(R.string.camera_user, false, user)
    private val secret = field(R.string.camera_password, true, password)
    private val remember =
        CheckBox(context).apply {
            setText(R.string.control_remember)
            isSaveEnabled = false
        }

    private val useVideo = Button(context).apply {
        setAllCaps(false)
        setText(R.string.access23_use_video)
        isSaveEnabled = false
        setOnClickListener {
            // Only fill this form. Keep the saved control login and the chosen transport intact.
            login.setText(camera.user)
            secret.setText(camera.password)
            remember.isChecked = false
            expanded(false)
        }
    }

    init {
        orientation = VERTICAL
        isSaveEnabled = false
        addView(toggle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(details, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(useVideo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        details.addView(remember)
        val restore =
            Button(context).apply {
                setAllCaps(false)
                setText(R.string.control_reset)
                setOnClickListener { restoreLogin() }
            }
        details.addView(restore, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        details.addView(TextView(context).apply { setText(R.string.access23_edit_hint) })
        expanded(false)
        toggle.setOnClickListener { expanded(details.visibility != View.VISIBLE) }
    }

    fun onReset(action: () -> Unit) {
        reset = action
    }

    /** This confirmation is local to the form. It cannot change a lockout or start a request. */
    fun protectControl(unreadable: Boolean, confirmGuest: Boolean = false, forLight: Boolean = false) {
        check(review == null)
        checkGuest = confirmGuest
        mustReview = unreadable || DvripLightingClient.needsReview(context, camera.host())
        if (unreadable) addView(TextView(context).apply { setText(R.string.control30_unreadable) }, 0)
        else if (mustReview) addView(TextView(context).apply { setText(R.string.control30_help) }, 0)
        else if (forLight) {
            videoHint = TextView(context).apply { setText(R.string.control30_video) }
            addView(videoHint, 0)
        }
        review = CheckBox(context).apply {
            isSaveEnabled = false
            setOnCheckedChangeListener { _, _ -> error = null }
            this@ControlFields.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        login.doAfterTextChanged { refreshReview() }
        secret.doAfterTextChanged { refreshReview() }
        refreshReview()
        if (mustReview || (checkGuest && user().isEmpty())) expanded(true)
    }

    private fun refreshReview() {
        val guest = user().isEmpty()
        videoHint?.visibility =
            if (!mustReview && !guest && user() == camera.user && password() == camera.password) View.VISIBLE else View.GONE
        review?.apply {
            isChecked = false
            error = null
            setText(if (guest) R.string.control30_guest else R.string.control30_check)
            visibility = if (mustReview || (checkGuest && guest)) View.VISIBLE else View.GONE
        }
    }

    private fun restoreLogin() {
        if (!CameraVault.forgetControls(context, camera.id)) {
            Toast.makeText(context, R.string.save_error, Toast.LENGTH_SHORT).show()
            return
        }
        login.setText(camera.user)
        secret.setText(camera.password)
        remember.isChecked = false
        reset?.invoke()
        expanded(false)
    }

    private fun field(
        hint: Int,
        password: Boolean,
        value: String,
    ): EditText {
        val input = EditText(context)
        input.setSingleLine(true)
        input.isSaveEnabled = false
        input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        val variation =
            if (password) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        input.inputType = InputType.TYPE_CLASS_TEXT or variation
        if (password) input.transformationMethod = MaskPassword()
        input.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        input.filters = arrayOf(InputFilter.LengthFilter(FIELD_LENGTH))
        input.setHint(hint)
        input.setText(value)
        details.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return input
    }

    /** Mask even the last character on screen captures. The source Editable can change in place. */
    private class MaskPassword : PasswordTransformationMethod() {
        override fun getTransformation(
            source: CharSequence,
            view: View,
        ): CharSequence =
            object : CharSequence {
                override val length: Int get() = source.length

                override fun get(index: Int): Char = '•'

                override fun subSequence(
                    startIndex: Int,
                    endIndex: Int,
                ): CharSequence = "•".repeat(endIndex - startIndex)

                override fun toString() = "•".repeat(length)
            }
    }

    private fun expanded(open: Boolean) {
        details.visibility = if (open) View.VISIBLE else View.GONE
        val same = user() == camera.user && password() == camera.password
        val available = camera.user.isNotEmpty() && valid(camera.user, camera.password)
        useVideo.visibility = if (!open && !same && available) View.VISIBLE else View.GONE
        toggle.setText(
            when {
                open -> R.string.control_fold
                !valid(user(), password()) -> R.string.access23_fix
                user().isEmpty() -> R.string.access23_enter
                same -> R.string.access23_video_edit
                else -> R.string.access23_separate_edit
            },
        )
    }

    fun ready(): Boolean {
        if (!valid(user(), password())) {
            expanded(true)
            login.error = context.getString(R.string.control_invalid)
            return false
        }
        review?.let { confirmation ->
            if (!mustReview && DvripLightingClient.needsReview(context, camera.host())) {
                mustReview = true
                refreshReview()
            }
            if (confirmation.visibility == View.VISIBLE && !confirmation.isChecked) {
                expanded(true)
                confirmation.error = context.getString(R.string.control30_required)
                confirmation.requestRectangleOnScreen(android.graphics.Rect(0, 0, confirmation.width, confirmation.height))
                Toast.makeText(context, R.string.control30_required, Toast.LENGTH_SHORT).show()
                return false
            }
        }
        return true
    }

    fun user(): String = login.text.toString()

    fun password(): String = secret.text.toString()

    fun remember(): Boolean = remember.isChecked

    /** The integrated sign-in screen has a single, more specific opt-in. */
    fun useSeparateConsent(onEdit: () -> Unit) {
        remember.isChecked = false
        remember.visibility = View.GONE
        login.doAfterTextChanged { onEdit() }
        secret.doAfterTextChanged { onEdit() }
    }

    fun clear() {
        login.setText("")
        secret.setText("")
        remember.isChecked = false
    }

    companion object {
        @JvmStatic
        fun valid(
            user: String?,
            password: String?,
        ): Boolean {
            if (user == null || password == null) return false
            if (!OnvifMediaCodec.credential(user) || !OnvifMediaCodec.credential(password)) return false
            return if (user.isEmpty()) password.isEmpty() else user.trim { it <= ' ' }.isNotEmpty()
        }
    }
}
