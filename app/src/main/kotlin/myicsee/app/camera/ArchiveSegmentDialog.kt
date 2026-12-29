package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import myicsee.app.R
import myicsee.core.ArchiveBrowse
import myicsee.core.ArchiveNavigation
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val PREVIEW_TTL_MS = 60_000L
private const val FASTEST_SPEED = 4
private const val JUMP_SECONDS = 30

/** Choose a new bounded playback request; no guessed camera seek command. */
internal class ArchiveSegmentDialog(
    private val activity: Activity,
    private val source: ArchiveSource,
    private val initialOffset: Int,
    private val selection: Selection,
    private val exporter: Export,
) : AutoCloseable {
    fun interface Selection {
        fun selected(
            offset: Int,
            speed: Int,
        )
    }

    fun interface Export {
        fun selected(offset: Int, duration: Int)
    }

    private var dialog: AlertDialog? = null
    private var closed = false
    private var preview: ArchiveExportDialog? = null
    private var image: ImageView? = null
    private var bitmap: Bitmap? = null
    private val erase = Runnable { clearImage() }

    private fun clearImage() {
        image?.removeCallbacks(erase)
        image?.setImageDrawable(null)
        image?.visibility = View.GONE
        bitmap?.recycle()
        bitmap = null
    }

    private fun previewControl(form: LinearLayout, seek: SeekBar) {
        image = ImageView(activity).apply {
            adjustViewBounds = true
            visibility = View.GONE
            contentDescription = activity.getString(R.string.events20_preview)
            form.addView(this)
        }
        form.addView(TextView(activity).apply { setText(R.string.events20_preview_note) })
        form.addView(Button(activity).apply {
            setAllCaps(false)
            setText(R.string.events20_preview)
            setOnClickListener {
                if (closed) return@setOnClickListener
                preview?.close()
                clearImage()
                val position = seek.progress
                preview = ArchiveExportDialog(activity, source, position) { frame ->
                    if (closed || position != seek.progress) {
                        frame.recycle()
                    } else {
                        bitmap = frame
                        image?.setImageBitmap(frame)
                        image?.visibility = View.VISIBLE
                        image?.postDelayed(erase, PREVIEW_TTL_MS)
                    }
                }.also { it.show() }
            }
        })
    }

    private fun jumpButtons(
        form: LinearLayout,
        seek: SeekBar,
        window: ArchiveNavigation.Window,
    ) {
        val moves = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for (delta in listOf(-JUMP_SECONDS, JUMP_SECONDS)) {
            moves.addView(
                Button(activity).apply {
                    setAllCaps(false)
                    setText(
                        if (delta <
                            0
                        ) {
                            R.string.archive_back_30
                        } else {
                            R.string.archive_forward_30
                        },
                    )
                    setOnClickListener { seek.progress = ArchiveBrowse.shift(seek.progress, delta, window.seconds) }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        form.addView(moves)
    }

    private fun speedControl(form: LinearLayout): RadioGroup {
        val group = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        for (n in listOf(1, 2, FASTEST_SPEED)) {
            val button =
                RadioButton(activity).apply {
                    id = android.view.View.generateViewId()
                    tag = n
                    text =
                        activity.getString(R.string.archive_speed_multiplier, n)
                }
            group.addView(button)
            if (n == 1) group.check(button.id)
        }
        form.addView(group)
        form.addView(TextView(activity).apply { setText(R.string.archive_speed_note) })
        return group
    }

    fun show() {
        if (closed || activity.isFinishing) return
        val window = ArchiveNavigation.window(source.day, source.entry.begin, source.entry.end) ?: return
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val formatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
        form.addView(TextView(activity).apply { setText(R.string.events20_a) })
        val info = TextView(activity)
        form.addView(info)
        val seek =
            SeekBar(activity).apply {
                max = window.seconds - 1
                progress = initialOffset.coerceIn(0, max)
                isEnabled = max > 0
            }
        form.addView(seek)
        jumpButtons(form, seek, window)
        previewControl(form, seek)
        form.addView(TextView(activity).apply { setText(R.string.events20_b) })
        val bounds = TextView(activity)
        form.addView(bounds)
        val end = SeekBar(activity).apply {
            contentDescription = activity.getString(R.string.events20_b)
            max = ArchiveBrowse.MAX_EXPORT_SECONDS - 1
            progress = max
        }
        seek.contentDescription = activity.getString(R.string.events20_a)
        form.addView(end)

        fun exportDuration() = ArchiveBrowse.exportDuration(window.seconds, seek.progress, end.progress + 1)

        fun updateBounds() {
            val part = window.interval(seek.progress, exportDuration())
            bounds.text = activity.getString(
                R.string.events20_bounds,
                part.start.format(formatter),
                part.end.format(formatter),
                exportDuration(),
            )
        }
        end.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) = updateBounds()

                override fun onStartTrackingTouch(view: SeekBar) = Unit

                override fun onStopTrackingTouch(view: SeekBar) = Unit
            },
        )

        fun update() {
            clearImage()
            val full = end.progress == end.max
            end.max = ArchiveBrowse.exportDuration(window.seconds, seek.progress, ArchiveBrowse.MAX_EXPORT_SECONDS) - 1
            if (full) end.progress = end.max
            end.isEnabled = end.max > 0
            updateBounds()
            val part = window.interval(seek.progress)
            info.text =
                activity.getString(R.string.archive_interval, part.start.format(formatter), part.end.format(formatter))
        }
        seek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    view: SeekBar,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    update()
                }

                override fun onStartTrackingTouch(view: SeekBar) = Unit

                override fun onStopTrackingTouch(view: SeekBar) = Unit
            },
        )
        update()
        val group = speedControl(form)
        form.addView(TextView(activity).apply { setText(R.string.archive_export_note) })
        dialog =
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.archive_choose_fragment)
                .setView(ScrollView(activity).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.archive_export_action) { _, _ ->
                    if (!closed) {
                        val offset = seek.progress
                        close()
                        exporter.selected(offset, exportDuration())
                    }
                }.setPositiveButton(R.string.archive_play_title) { _, _ ->
                    if (!closed) {
                        val offset = seek.progress
                        val speed = (group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? Int) ?: 1
                        close()
                        selection.selected(offset, speed)
                    }
                }.create()
                .also { d ->
                    d.setOnDismissListener { close() }
                    d.show()
                }
    }

    override fun close() {
        if (closed) return
        closed = true
        preview?.close()
        preview = null
        clearImage()
        image = null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }
}
