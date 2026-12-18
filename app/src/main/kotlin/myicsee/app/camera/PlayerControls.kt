package myicsee.app.camera

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import kotlin.math.roundToInt

/** The secure SurfaceView stays in place. Only the surrounding native controls are styled. */
internal object PlayerControls {
    private const val MINT = 0xff66e6c6.toInt()
    private const val INK = 0xff042d28.toInt()
    private const val NORMAL = 0xff192738.toInt()
    private val selected = intArrayOf(android.R.attr.state_selected)
    private val disabled = intArrayOf(-android.R.attr.state_enabled)
    private val pressed = intArrayOf(android.R.attr.state_focused)
    private val other = intArrayOf()

    private fun View.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    @JvmStatic fun heading(parent: LinearLayout, @StringRes label: Int) {
        parent.addView(TextView(parent.context).apply {
            setText(label)
            isAccessibilityHeading = true
            setTextColor(0xffadbdcf.toInt())
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(6), dp(14), dp(6), dp(6))
        })
    }

    @JvmStatic fun style(button: Button, @DrawableRes icon: Int, @StringRes label: Int, prominent: Boolean = false) {
        with(button) {
            if (label != 0) setText(label)
            isAllCaps = false
            stateListAnimator = null
            elevation = 0f
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            minWidth = 0
            minHeight = dp(50)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            val foreground = ColorStateList(arrayOf(selected, disabled, other),
                intArrayOf(INK, 0xff8595a8.toInt(), if (prominent) INK else 0xffedf5fe.toInt()))
            setTextColor(foreground)
            fun face(color: Int, focused: Boolean = false) = GradientDrawable().apply {
                cornerRadius = button.dp(15).toFloat()
                setColor(color)
                if (focused) setStroke(button.dp(2), MINT)
            }
            val states = StateListDrawable().apply {
                addState(selected, face(MINT))
                addState(disabled, face(0xff121c28.toInt()))
                addState(pressed, face(if (prominent) MINT else NORMAL, true))
                addState(other, face(if (prominent) MINT else NORMAL))
            }
            backgroundTintList = null
            background = RippleDrawable(ColorStateList.valueOf(0x4478efd6), states, null)
            if (icon != 0) {
                val glyph = context.getDrawable(icon)?.mutate()
                glyph?.setTintList(foreground)
                glyph?.setBounds(0, 0, dp(20), dp(20))
                compoundDrawablePadding = dp(7)
                setCompoundDrawablesRelative(glyph, null, null, null)
            }
            (layoutParams as? LinearLayout.LayoutParams)?.let {
                val gap = dp(4)
                it.setMargins(gap, gap, gap, gap)
                layoutParams = it
            }
        }
    }

    @JvmStatic fun tile(button: Button, @DrawableRes icon: Int, @StringRes label: Int) =
        style(button, icon, label)

    @JvmStatic fun iconButton(button: Button, @DrawableRes icon: Int, @StringRes label: Int) {
        tile(button, 0, 0)
        button.contentDescription = button.context.getString(label)
        button.text = ""
        button.setPadding(button.dp(12), 0, button.dp(12), 0)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        button.compoundDrawableTintList = button.textColors
    }
}
