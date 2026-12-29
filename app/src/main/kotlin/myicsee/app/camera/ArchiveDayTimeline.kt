package myicsee.app.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import myicsee.app.R
import myicsee.core.ArchiveCue
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchiveUiPolicy
import myicsee.core.TimelineViewport
import java.time.Duration
import java.time.LocalDate
import java.util.Locale

private const val BOTH_INSETS_DP = 24
private const val DIVISIONS = 4
private const val INSET_DP = 12
private const val LABEL_SP = 12
private const val LABEL_WIDTH_DP = 64
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60
private const val TEXT_OFFSET_DP = 4

/** Zoomable day overview. Tap a reported interval; list remains accessible alternative. */
internal class ArchiveDayTimeline(
    context: Context,
    day: LocalDate,
    entries: List<DvripArchiveCatalog.Entry>,
) : View(context) {
    constructor(context: Context) : this(context, LocalDate.now(), emptyList())

    fun interface Selection {
        fun selected(
            indices: IntArray,
            second: Int,
        )
    }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = day.atStartOfDay()
    private val ranges =
        entries.map { entry ->
            ArchiveNavigation.window(day, entry.begin, entry.end)?.let {
                Duration.between(start, it.start).seconds.toInt() to Duration.between(start, it.end).seconds.toInt()
            } ?: (0 to 0)
        }
    private var viewport = TimelineViewport()
    private var selection: Selection? = null
    private var selectedSecond: Int? = null
    private var downX = 0f
    private var downY = 0f
    private var dragged = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        contentDescription = context.getString(R.string.archive_timeline_desc)
    }

    fun setSelection(listener: Selection) {
        selection = listener
        isClickable = true
        isFocusable = true
    }

    fun highlight(cue: ArchiveCue): ArchiveCue.Jump? {
        val jump = cue.locate(start.toLocalDate(), ranges) ?: return null
        focusSecond(jump.second)
        return jump
    }

    fun search(second: Int): List<ArchiveCue.Jump> = ArchiveTimeSearch.locate(second, ranges)

    fun focusSecond(second: Int) {
        viewport = TimelineViewport()
        selectedSecond = second
        zoom(1)
        zoom(1)
    }

    fun zoom(direction: Int) {
        viewport = ArchiveUiPolicy.zoom(viewport, direction, selectedSecond)
        invalidate()
    }

    fun page(direction: Int) {
        viewport = viewport.page(direction)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = INSET_DP * density
        val bottom = height - INSET_DP * density
        if (bottom <= top) return
        val x = LABEL_WIDTH_DP * density
        val right = (width - INSET_DP * density).coerceAtLeast(x + 1)

        fun y(second: Int) = top + (bottom - top) * (second - viewport.start) / viewport.span.toFloat()
        paint.color = 0xff405060.toInt()
        canvas.drawRect(x, top, right, bottom, paint)
        paint.color = 0xff4ea995.toInt()
        val end = viewport.start + viewport.span
        for ((a, b) in ranges) {
            val lo = maxOf(a, viewport.start)
            val hi = minOf(b, end)
            if (hi <= lo) continue
            val startY = y(lo)
            canvas.drawRect(x, startY, right, y(hi).coerceAtLeast(startY + 1).coerceAtMost(bottom), paint)
        }
        paint.color = 0xffb5c3d0.toInt()
        paint.textSize = LABEL_SP * density
        for (i in 0..DIVISIONS) {
            val second = viewport.start + viewport.span * i / DIVISIONS
            canvas.drawText(
                String.format(
                    Locale.ROOT,
                    "%02d:%02d",
                    second / SECONDS_PER_HOUR,
                    (second / SECONDS_PER_MINUTE) % SECONDS_PER_MINUTE,
                ),
                TEXT_OFFSET_DP * density,
                y(second) + TEXT_OFFSET_DP * density,
                paint,
            )
        }
        selectedSecond?.takeIf { it >= viewport.start && it < end }?.let {
            paint.color = 0xffffbf72.toInt()
            paint.strokeWidth = 2 * density
            canvas.drawLine(x, y(it), right, y(it), paint)
            paint.textSize = LABEL_SP * density
            val label =
                String.format(
                    Locale.ROOT,
                    "%02d:%02d:%02d",
                    it / SECONDS_PER_HOUR,
                    it / SECONDS_PER_MINUTE % SECONDS_PER_MINUTE,
                    it % SECONDS_PER_MINUTE,
                )
            canvas.drawText(
                label,
                x + TEXT_OFFSET_DP * density,
                (y(it) - TEXT_OFFSET_DP * density).coerceAtLeast(
                    top + INSET_DP * density,
                ),
                paint,
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (selection == null) return super.onTouchEvent(event)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragged = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(event.x - downX) > slop ||
                    kotlin.math.abs(event.y - downY) > slop
                ) {
                    dragged = true
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragged = true
                true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragged && event.x >= LABEL_WIDTH_DP * density && height > BOTH_INSETS_DP * density) {
                    val f =
                        ((event.y - INSET_DP * density) / (height - BOTH_INSETS_DP * density)).toDouble().coerceIn(
                            0.0,
                            1.0,
                        )
                    val second = viewport.secondAt(f)
                    val hits = viewport.hits(second, ranges)
                    selectedSecond = second
                    invalidate()
                    performClick()
                    if (hits.isEmpty()) {
                        Toast.makeText(context, R.string.archive_timeline_gap, Toast.LENGTH_SHORT).show()
                    } else {
                        selection?.selected(hits.toIntArray(), second)
                    }
                }
                true
            }
            else -> super.onTouchEvent(event)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
