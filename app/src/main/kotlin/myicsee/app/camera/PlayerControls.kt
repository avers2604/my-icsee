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

private const val GLYPH_DP = 20
private const val GLYPH_GAP_DP = 7
private const val GUTTER_DP = 3
private const val HEADING_INSET_DP = 5
private const val HEADING_TOP_DP = 12
private const val ICON_INSET_DP = 12
private const val LABEL_SP = 14f
private const val RADIUS_DP = 14
private const val RIPPLE_TINT = 0x4478efd6
private const val TARGET_DP = 48
private const val TILE_INSET_DP = 8

/** The video SurfaceView stays in place. Only the surrounding native controls are styled. */
internal object PlayerControls {
    private const val MINT = 0xff50dfcc.toInt()
    private const val INK = 0xff05302f.toInt()
    private const val NORMAL = 0xff162638.toInt()
    private val selected = intArrayOf(android.R.attr.state_selected)
    private val disabled = intArrayOf(-android.R.attr.state_enabled)
    private val focused = intArrayOf(android.R.attr.state_focused)
    private val selectedFocus = intArrayOf(android.R.attr.state_focused, android.R.attr.state_selected)
    private val other = intArrayOf()

    private fun View.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    @JvmStatic fun heading(
        parent: LinearLayout,
        @StringRes label: Int,
    ) {
        parent.addView(
            TextView(parent.context).apply {
                setText(label)
                isAccessibilityHeading = true
                setTextColor(0xffa3b7cb.toInt())
                textSize = LABEL_SP
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(HEADING_INSET_DP), dp(HEADING_TOP_DP), dp(HEADING_INSET_DP), dp(HEADING_INSET_DP))
            },
        )
    }

    @JvmStatic fun style(
        button: Button,
        @DrawableRes icon: Int,
        @StringRes label: Int,
        prominent: Boolean = false,
    ) {
        with(button) {
            if (label != 0) setText(label)
            isAllCaps = false
            stateListAnimator = null
            elevation = 0f
            gravity = Gravity.CENTER
            textSize = LABEL_SP
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(TARGET_DP)
            setPadding(dp(TILE_INSET_DP), dp(TILE_INSET_DP), dp(TILE_INSET_DP), dp(TILE_INSET_DP))
            val foreground =
                ColorStateList(
                    arrayOf(selected, disabled, other),
                    intArrayOf(INK, 0xff8595a8.toInt(), if (prominent) INK else 0xffedf5fe.toInt()),
                )
            setTextColor(foreground)

            fun face(
                color: Int,
                focused: Boolean = false,
            ) = GradientDrawable().apply {
                cornerRadius = button.dp(RADIUS_DP).toFloat()
                setColor(color)
                if (focused) setStroke(button.dp(3), if (color == MINT) 0xfff8fffe.toInt() else MINT)
            }
            // Keep the fill in sync with the label even before the first press.
            backgroundTintList = null
            background = StateListDrawable().apply {
                addState(selectedFocus, face(MINT, true))
                addState(selected, face(MINT))
                addState(disabled, face(0xff121c28.toInt()))
                addState(focused, face(if (prominent) MINT else NORMAL, true))
                addState(other, face(if (prominent) MINT else NORMAL))
            }
            button.foreground = RippleDrawable(ColorStateList.valueOf(RIPPLE_TINT), null, face(-1))
            refreshDrawableState()
            background.setState(drawableState)
            if (icon != 0) {
                val glyph = context.getDrawable(icon)?.mutate()
                glyph?.setTintList(foreground)
                glyph?.setBounds(0, 0, dp(GLYPH_DP), dp(GLYPH_DP))
                compoundDrawablePadding = dp(GLYPH_GAP_DP)
                setCompoundDrawablesRelative(glyph, null, null, null)
            }
            (layoutParams as? LinearLayout.LayoutParams)?.let {
                val gap = dp(GUTTER_DP)
                it.setMargins(gap, gap, gap, gap)
                layoutParams = it
            }
        }
    }

    /** The red treatment denotes an active recording. The idle camera uses a small coral glyph. */
    fun recording(button: Button, timer: Boolean) {
        val coral = 0xffffb6ac.toInt()
        val dark = 0xff451511.toInt()
        val muted = 0xff9aabbc.toInt()
        val palette = ColorStateList(
            arrayOf(selected, disabled, other),
            intArrayOf(dark, muted, if (timer) coral else LiveLayout.TEXT),
        )
        fun face(color: Int, outline: Boolean = false) = GradientDrawable().apply {
            cornerRadius = button.dp(RADIUS_DP).toFloat()
            setColor(color)
            if (outline) setStroke(button.dp(3), 0xfff8fffe.toInt())
        }
        val colors = StateListDrawable().apply {
            addState(selectedFocus, face(coral, true))
            addState(selected, face(coral))
            addState(disabled, face(0xff121c28.toInt()))
            addState(focused, face(if (timer) dark else NORMAL, true))
            addState(other, face(if (timer) dark else NORMAL))
        }
        button.background = RippleDrawable(ColorStateList.valueOf(0x55ffb6ac), colors, null)
        button.setTextColor(palette)
        button.compoundDrawableTintList = ColorStateList(
            arrayOf(selected, disabled, other),
            intArrayOf(dark, muted, coral),
        )
    }

    @JvmStatic fun tile(
        button: Button,
        @DrawableRes icon: Int,
        @StringRes label: Int,
    ) = style(button, icon, label)

    @JvmStatic fun iconButton(
        button: Button,
        @DrawableRes icon: Int,
        @StringRes label: Int,
    ) {
        tile(button, 0, 0)
        button.contentDescription = button.context.getString(label)
        button.text = ""
        button.setPadding(button.dp(ICON_INSET_DP), 0, button.dp(ICON_INSET_DP), 0)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        button.compoundDrawableTintList = button.textColors
    }
}
