package myicsee.app.camera

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.widget.doAfterTextChanged
import myicsee.app.R
import kotlin.math.roundToInt

/** Player presentation. Never replace a SurfaceView when only the controls change. */
internal object LiveLayout {
    const val PAPER = 0xff09121d.toInt()
    const val TEXT = 0xfff2f7fc.toInt()
    const val SUBTLE = 0xffa3b7cb.toInt()
    const val ACCENT = 0xff50dfcc.toInt()
    private const val MIN_ROW_DP = 288
    private const val LIVE_DOT_DP = 7
    private const val LABEL_SP = 12f
    private const val BUTTON_DP = 72
    private const val BUTTON_INSET = 8
    private const val EDGE_DP = 3
    private const val ICON_GAP = 6
    private const val TITLE_SP = 16f
    private const val TITLE_INSET = 5
    private const val CLOSE_DP = 48
    private const val HINT_INSET = 8
    private const val HINT_SP = 14f

    @JvmStatic fun dp(
        context: Context,
        value: Int,
    ) = (context.resources.displayMetrics.density * value).roundToInt()

    class Body(
        context: Context,
    ) : LinearLayout(context) {
        private var single = false
        private val videoSize = LiveVideoSize(context)

        internal fun bindFrames(
            first: CameraVideoFrame,
            second: CameraVideoFrame?,
        ) {
            videoSize.bind(first, second)
            requestLayout()
        }

        fun single(value: Boolean) {
            if (value != single) {
                single = value
                requestLayout()
            }
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val portrait = single && childCount == 2 && orientation == VERTICAL
            if (portrait &&
                MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
            ) {
                val height = MeasureSpec.getSize(heightMeasureSpec)
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val grid = getChildAt(0)
                val params = grid.layoutParams as LayoutParams
                params.height = videoSize.height(grid, width, height, getChildAt(1).visibility == GONE)
                params.weight = 0f
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    @JvmStatic fun status(status: TextView) {
        with(status) {
            textSize = LABEL_SP
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(context, ICON_GAP)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTextColor(SUBTLE)
            val live = context.getString(R.string.audio_preview_live)
            val size = dp(context, LIVE_DOT_DP)
            val dot =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ACCENT)
                    setBounds(0, 0, size, size)
                }
            doAfterTextChanged { text ->
                val active = live.contentEquals(text)
                setTextColor(if (active) ACCENT else SUBTLE)
                setCompoundDrawablesRelative(dot.takeIf { active }, null, null, null)
            }
        }
    }

    fun note(view: TextView, @StringRes label: Int) {
        with(view) {
            setText(label)
            setTextColor(SUBTLE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(context, 6), dp(context, 3), dp(context, 6), dp(context, 7))
        }
    }

    fun lensCaption(view: TextView, @StringRes label: Int) {
        with(view) {
            setText(label)
            setTextColor(SUBTLE)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setBackgroundColor(0xff101c29.toInt())
            setPadding(dp(context, 16), dp(context, 5), dp(context, 16), dp(context, 5))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    }

    @JvmStatic fun quick(
        b: Button,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        main: Boolean,
    ) {
        PlayerControls.style(b, 0, title, main)
        with(b) {
            minHeight = dp(context, BUTTON_DP)
            val inset = dp(context, BUTTON_INSET)
            setPadding(dp(context, EDGE_DP), inset, dp(context, EDGE_DP), inset)
            textSize = LABEL_SP
            compoundDrawablePadding = dp(context, ICON_GAP)
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
            compoundDrawableTintList =
                if (main) {
                    textColors
                } else {
                    ColorStateList(
                        arrayOf(
                            intArrayOf(android.R.attr.state_selected),
                            intArrayOf(-android.R.attr.state_enabled),
                            intArrayOf(),
                        ),
                        intArrayOf(0xff05302f.toInt(), 0xff8595a8.toInt(), 0xff9ad6ed.toInt()),
                    )
                }
        }
    }

    @JvmStatic fun fitLabel(
        button: Button,
        @StringRes fullId: Int,
        @StringRes shortId: Int,
    ) {
        val full = button.context.getString(fullId)
        val compact = button.context.getString(shortId)
        button.contentDescription = full
        button.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val room = right - left - button.compoundPaddingLeft - button.compoundPaddingRight
            val label = if (button.paint.measureText(full) <= room) full else compact
            if (!label.contentEquals(button.text)) button.text = label
        }
    }

    class QuickRow(
        context: Context,
    ) : LinearLayout(context) {
        constructor(context: Context, pan: Button, listen: Button, talk: Button, light: Button) : this(context) {
            addPair(pan, listen)
            addPair(talk, light)
        }

        private fun addPair(
            a: Button,
            b: Button,
        ) {
            val pair = LinearLayout(context)
            addView(pair, LayoutParams(0, WRAP_CONTENT, 1f))
            pair.addView(a, LayoutParams(0, MATCH_PARENT, 1f))
            pair.addView(b, LayoutParams(0, MATCH_PARENT, 1f))
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val scale = resources.configuration.fontScale.coerceAtLeast(1f)
            val wrap = MeasureSpec.getSize(widthMeasureSpec) < dp(context, MIN_ROW_DP) * scale
            val direction = if (wrap) VERTICAL else HORIZONTAL
            if (orientation != direction) {
                orientation = direction
                for (i in 0 until childCount) {
                    val item = getChildAt(i).layoutParams as LayoutParams
                    item.width = if (wrap) MATCH_PARENT else 0
                    item.weight = if (wrap) 0f else 1f
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    @JvmStatic fun panHeading(
        heading: LinearLayout,
        @StringRes label: Int,
        back: Runnable,
    ) {
        val context = heading.context
        val title =
            TextView(context).apply {
                setText(label)
                textSize = TITLE_SP
                setTextColor(TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(context, TITLE_INSET), 0, dp(context, TITLE_INSET), 0)
                isAccessibilityHeading = true
            }
        heading.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val exit = Button(context)
        val side = dp(context, CLOSE_DP)
        heading.addView(exit, LinearLayout.LayoutParams(side, side))
        PlayerControls.iconButton(exit, R.drawable.ic_close, R.string.nav_back)
        exit.setOnClickListener { back.run() }
    }

    @JvmStatic fun hint(label: TextView) {
        with(label) {
            val pad = dp(context, HINT_INSET)
            gravity = Gravity.CENTER
            setTextColor(SUBTLE)
            setPadding(pad, pad, pad, pad)
            textSize = HINT_SP
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    }
}
