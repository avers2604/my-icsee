package myicsee.app.camera

import android.app.Activity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import myicsee.app.R

/** Nothing is enabled or restored automatically when opening another camera or lens. */
internal class VisionEventChoices(private val host: Activity, private val replay: EncodedReplay?) {
    private fun check(label: Int) = CheckBox(host).apply {
        isSaveEnabled = false
        setText(label)
    }

    private val journal = check(R.string.vision28_journal)
    private val animals = check(R.string.vision28_animals)
    private val vehicles = check(R.string.vision28_vehicles)
    private val unattended = check(R.string.conditions29_bag)
    private val crossing = check(R.string.vision28_crossing)
    private val dwell = check(R.string.vision28_dwell)
    private val clips = check(R.string.vision28_clips)
    private val divider = SeekBar(host).apply {
        isSaveEnabled = false
        max = 90
        min = 10
        progress = 50
    }

    fun addTo(form: LinearLayout) {
        val detail = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(LiveLayout.dp(host, 16), 0, 0, 0)
            addView(TextView(host).apply { setText(R.string.vision28_note) })
            addView(animals)
            addView(vehicles)
            addView(unattended)
            addView(dwell)
            addView(crossing)
            val label = TextView(host)
            fun update() {
                label.text = host.getString(R.string.vision28_position, divider.progress)
                divider.contentDescription = label.text
                label.visible(crossing.isChecked)
                divider.visible(crossing.isChecked)
            }
            addView(label)
            addView(divider)
            update()
            crossing.setOnCheckedChangeListener { _, _ -> update() }
            divider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, value: Int, user: Boolean) = update()
                override fun onStartTrackingTouch(view: SeekBar) = Unit
                override fun onStopTrackingTouch(view: SeekBar) = Unit
            })
            if (replay?.seconds == 0) addView(clips)
            else if (replay != null) addView(TextView(host).apply { setText(R.string.vision28_manual) })
            visible(false)
        }
        journal.setOnCheckedChangeListener { _, enabled ->
            if (!enabled) {
                for (check in listOf(animals, vehicles, unattended, crossing, dwell, clips)) check.isChecked = false
            }
            detail.visible(enabled)
        }
        form.addView(journal)
        form.addView(detail)
    }

    fun options(): VisionEventOptions? = if (!journal.isChecked) null else VisionEventOptions(
        animals = animals.isChecked,
        vehicles = vehicles.isChecked,
        unattended = unattended.isChecked,
        crossingAt = divider.progress.takeIf { crossing.isChecked },
        dwell = dwell.isChecked,
        clips = clips.isChecked && replay?.seconds == 0,
    )
}
