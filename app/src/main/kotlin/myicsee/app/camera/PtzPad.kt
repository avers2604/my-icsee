package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import myicsee.app.R
import myicsee.app.camera.LiveLayout.dp
import myicsee.app.camera.OnvifMediaCodec.Direction

/** A physical compass, also in RTL. Five independent hit targets and accessibility nodes. */
internal object PtzPad {
    private const val DIAMETER = 196
    private const val MARGIN = 4
    private const val ARROW_DP = 56
    private const val COMPACT_ARROW_DP = 48
    private const val COMPACT_STOP_DP = 52
    private const val FLOAT_ALPHA = 0.88f
    const val STOP_DP = 64
    private const val STOP_PADDING = 12
    private const val STOP_SP = 15f
    private const val RADIUS_DP = 8
    private const val STROKE_DP = 2.6f
    private const val QUARTER_TURN = 90f
    private const val STOP_INK = 0xff042d28.toInt()
    private const val STOP_DISABLED = 0xff37565a.toInt()
    private const val STOP_FACE = 0xff66e6c6.toInt()
    private const val STOP_RIPPLE = 0x4433474c
    private const val ARROW_DISABLED = 0xff778b9d.toInt()
    private const val ARROW_SELECTED = 0xff05302f.toInt()
    private const val ARROW_INK = 0xffe6f4ff.toInt()
    private const val ARROW_FOCUS = 0xff2a4862.toInt()
    private const val ARROW_RIPPLE = 0x4450dfcc

    fun interface Action {
        fun press(direction: Direction?)
    }

    @JvmStatic
    fun add(
        panel: LinearLayout,
        actions: MutableList<Button>,
        action: Action,
    ): Button {
        val c = panel.context
        val diameter = dp(c, DIAMETER)
        val slot =
            LinearLayout.LayoutParams(diameter, diameter).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(c, MARGIN), 0, dp(c, MARGIN))
            }
        val ring =
            FrameLayout(c).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setBackgroundResource(R.drawable.ptz_dial)
            }
        panel.addView(ring, slot)

        fun addKey(
            dir: Direction?,
            gravity: Int,
        ): Button {
            val side = dp(c, if (dir == null) STOP_DP else ARROW_DP)
            val edge = dp(c, MARGIN)
            val position = FrameLayout.LayoutParams(side, side, gravity)
            position.setMargins(edge, edge, edge, edge)
            val button = if (dir == null) Button(c) else Arrow(c, dir)
            ring.addView(button, position)
            styleKey(button)
            if (dir == null) styleStop(button, side) else styleArrow(button, dir)
            actions.add(button)
            button.setOnClickListener { action.press(dir) }
            return button
        }
        addKey(Direction.UP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        addKey(Direction.LEFT, Gravity.START or Gravity.CENTER_VERTICAL)
        val stop = addKey(null, Gravity.CENTER)
        addKey(Direction.RIGHT, Gravity.END or Gravity.CENTER_VERTICAL)
        addKey(Direction.DOWN, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        return stop
    }

    /** The small dial keeps all five hit targets at least 48 dp wide. */
    fun compact(
        ring: FrameLayout,
        enabled: Boolean,
    ) {
        ring.alpha = if (enabled) FLOAT_ALPHA else 1f
        // Blank spaces between keys must not start a swipe on the video underneath.
        ring.isClickable = enabled
        ring.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        for (index in 0 until ring.childCount) {
            val button = ring.getChildAt(index) as Button
            val stop = button.tag == null
            val normal = if (stop) STOP_DP else ARROW_DP
            val small = if (stop) COMPACT_STOP_DP else COMPACT_ARROW_DP
            val side = dp(ring.context, if (enabled) small else normal)
            button.layoutParams =
                button.layoutParams.apply {
                    width = side
                    height = side
                }
            if (stop) styleStop(button, side)
        }
    }

    private fun circle(color: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun styleKey(button: Button) {
        with(button) {
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            minimumWidth = 0
            minimumHeight = 0
            backgroundTintList = null
            gravity = Gravity.CENTER
        }
    }

    private fun styleStop(
        button: Button,
        side: Int,
    ) {
        with(button) {
            background = RippleDrawable(ColorStateList.valueOf(STOP_RIPPLE), circle(STOP_FACE), null)
            setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
                    intArrayOf(STOP_INK, STOP_DISABLED),
                ),
            )
            typeface = Typeface.DEFAULT_BOLD
            setText(R.string.ptz_halt)
            maxLines = 1
            letterSpacing = 0f
            textSize = STOP_SP
            val textWidth = paint.measureText(text.toString())
            val space = side - dp(context, STOP_PADDING)
            if (textWidth > space) setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * space / textWidth)
            contentDescription = context.getString(R.string.camera_ptz_stop)
        }
    }

    private fun styleArrow(
        button: Button,
        dir: Direction,
    ) {
        val faces =
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), circle(LiveLayout.ACCENT))
                addState(intArrayOf(android.R.attr.state_focused), circle(ARROW_FOCUS))
                addState(intArrayOf(), circle(Color.TRANSPARENT))
            }
        button.background = RippleDrawable(ColorStateList.valueOf(ARROW_RIPPLE), faces, circle(Color.WHITE))
        val label =
            when (dir) {
                Direction.LEFT -> R.string.ptz_left
                Direction.RIGHT -> R.string.ptz_right
                Direction.UP -> R.string.ptz_up
                Direction.DOWN -> R.string.ptz_down
            }
        button.contentDescription = button.context.getString(label)
    }

    // CameraTheme uses the platform Material theme. This code-only arrow draws and tints
    // its own chevron on API 30+ and is also used in builds without the vendor's AppCompat.
    @SuppressLint("ViewConstructor", "AppCompatCustomView")
    private class Arrow(
        c: Context,
        dir: Direction,
    ) : Button(c) {
        private val stroke =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = STROKE_DP * resources.displayMetrics.density
            }
        private val chevron =
            Path().apply {
                val r = dp(c, RADIUS_DP).toFloat()
                moveTo(-r, r / 2f)
                lineTo(0f, -r / 2f)
                lineTo(r, r / 2f)
            }
        private val angle =
            when (dir) {
                Direction.UP -> 0f
                Direction.RIGHT -> QUARTER_TURN
                Direction.DOWN -> 2 * QUARTER_TURN
                Direction.LEFT -> -QUARTER_TURN
            }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            stroke.color =
                when {
                    !isEnabled -> ARROW_DISABLED
                    isSelected -> ARROW_SELECTED
                    else -> ARROW_INK
                }
            val checkpoint = canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.rotate(angle)
            canvas.drawPath(chevron, stroke)
            canvas.restoreToCount(checkpoint)
        }
    }
}
