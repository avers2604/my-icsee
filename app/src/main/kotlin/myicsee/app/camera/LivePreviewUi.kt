package myicsee.app.camera

import android.animation.ValueAnimator
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import myicsee.core.PreviewLayoutPolicy

private const val SPACING_DIVISOR = 3
private const val OUTER_DP = 12
private const val SIDE_DP = 48
private const val NAME_SP = 18f
private const val DENSE_GRID = 4
private const val REVEAL_MS = 150L
private const val GRID_WEIGHT = 3f
private val MODES = listOf(1, 2, DENSE_GRID)

private fun Activity.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal fun View.visible(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}

private fun LinearLayout.fillHeight(view: View) = addView(view, LayoutParams(MATCH_PARENT, 0, 1f))

private fun LinearLayout.fillWidth(view: View) = addView(view, LayoutParams(0, WRAP_CONTENT, 1f))

private fun LinearLayout.addPair(
    first: Button,
    second: Button,
) {
    val row = LinearLayout(context)
    row.gravity = Gravity.CENTER_VERTICAL
    addView(row)
    row.fillWidth(first)
    row.fillWidth(second)
}

/** Builds controls once. Only the grid changes when switching sources. */
internal class LivePreviewUi(
    private val host: Activity,
) {
    val layout = host.column()
    val body = LiveLayout.Body(host)
    val controlPanel = host.column()
    val scroll = ScrollView(host)
    val status = TextView(host)
    val back = Button(host)
    val focusButton = Button(host)
    val lensToggle = Button(host)
    val firstSelect = Button(host)
    val secondSelect = Button(host)
    val lensControls = LinearLayout(host)
    val retry = Button(host)
    val control = Button(host)
    val audio = Button(host)
    val talk = Button(host)
    val light = Button(host)
    val quality = Button(host)
    val ai = Button(host)
    val archive = Button(host)
    val events = Button(host)
    val zones = Button(host)
    val settings = Button(host)
    val pip =
        if (host.packageManager.hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE,
            )
        ) {
            Button(host)
        } else {
            null
        }
    val prev = Button(host)
    val next = Button(host)
    val modes = MODES.associateWith { Button(host) }
    private val grid = host.column()
    private val gridControls = host.column()
    private val header = LinearLayout(host)
    private val name = TextView(host)
    private val pad = LiveLayout.dp(host, OUTER_DP)
    private var focused = false
    lateinit var first: CameraVideoFrame
        private set
    var second: CameraVideoFrame? = null
        private set
    var secondStatus: TextView? = null
        private set

    init {
        layout.setBackgroundColor(LiveLayout.PAPER)
        layout.setPadding(pad, pad, pad, pad)
        addHeader()
        layout.fillHeight(body)
        body.addView(grid)
        body.addView(scroll)
        scroll.addView(controlPanel)
        addLensControls()
        addActions()
        addModes()
        layout.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val extra = if (host.isInPictureInPictureMode || focused) 0 else pad
            view.setPadding(bars.left + extra, bars.top + extra, bars.right + extra, bars.bottom + extra)
            insets
        }
    }

    private fun addHeader() {
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(0, 0, 0, pad / 2)
        layout.addView(header)
        val side = LiveLayout.dp(host, SIDE_DP)
        header.addView(back, LayoutParams(side, side))
        PlayerControls.iconButton(back, R.drawable.ic_back, R.string.nav_back)
        val identity = host.column()
        identity.setPadding(
            pad * 2 / SPACING_DIVISOR,
            pad / SPACING_DIVISOR,
            pad * 2 / SPACING_DIVISOR,
            pad / SPACING_DIVISOR,
        )
        header.fillWidth(identity)
        with(name) {
            setTextColor(LiveLayout.TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = NAME_SP
            isAccessibilityHeading = true
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        identity.addView(name)
        LiveLayout.status(status)
        status.setText(R.string.camera_preview_connecting)
        identity.addView(status)
        header.addView(focusButton, LayoutParams(side, side))
        PlayerControls.iconButton(focusButton, R.drawable.ic_expand, R.string.preview_fullscreen)
    }

    private fun addLensControls() {
        controlPanel.addView(lensToggle)
        PlayerControls.tile(lensToggle, R.drawable.ic_camera, 0)
        controlPanel.addView(lensControls)
        lensControls.fillWidth(firstSelect)
        lensControls.fillWidth(secondSelect)
        PlayerControls.tile(firstSelect, 0, R.string.lens_select_first)
        PlayerControls.tile(secondSelect, 0, R.string.lens_select_second)
    }

    private fun addActions() {
        val buttons = host.column()
        controlPanel.addView(buttons)
        buttons.addView(retry)
        PlayerControls.style(retry, R.drawable.ic_refresh, R.string.camera_preview_retry, true)
        showRetry(false)
        PlayerControls.heading(buttons, R.string.player_actions)
        buttons.addView(LiveLayout.QuickRow(host, control, audio, talk, light))
        LiveLayout.quick(control, R.drawable.ic_ptz, R.string.player_ptz, true)
        LiveLayout.quick(audio, R.drawable.ic_audio, R.string.quick_listen, false)
        audio.contentDescription = host.getString(R.string.audio_enable)
        LiveLayout.quick(talk, R.drawable.ic_mic, R.string.quick_talk, false)
        talk.contentDescription = host.getString(R.string.talk_start)
        LiveLayout.quick(light, R.drawable.ic_bulb, R.string.quick_light, false)
        PlayerControls.heading(buttons, R.string.player_sections)
        buttons.addPair(archive, events)
        PlayerControls.heading(buttons, R.string.camera_details)
        buttons.addPair(quality, ai)
        buttons.addPair(zones, settings)
        PlayerControls.tile(quality, R.drawable.ic_quality, R.string.player_quality)
        PlayerControls.tile(archive, R.drawable.ic_archive, R.string.player_archive)
        PlayerControls.tile(events, R.drawable.ic_events, R.string.my_events)
        PlayerControls.tile(ai, R.drawable.ic_person, R.string.player_ai)
        PlayerControls.tile(settings, R.drawable.ic_settings, R.string.player_settings)
        LiveLayout.fitLabel(settings, R.string.player_settings, R.string.player_diagnostics_short)
        PlayerControls.tile(zones, R.drawable.ic_zone, R.string.player_zone_short)
        zones.contentDescription = host.getString(R.string.player_zones)
        pip?.let {
            buttons.addView(it)
            PlayerControls.tile(it, R.drawable.ic_pip, R.string.camera_pip)
            it.isEnabled = false
        }
    }

    private fun addModes() {
        controlPanel.addView(gridControls)
        PlayerControls.heading(gridControls, R.string.player_modes)
        val row = LinearLayout(host)
        gridControls.addView(row)
        modes.forEach { (mode, b) ->
            b.text = host.getString(R.string.camera_grid_mode, mode)
            row.fillWidth(b)
            PlayerControls.tile(b, 0, 0)
        }
        gridControls.addPair(prev, next)
        PlayerControls.tile(prev, 0, R.string.camera_grid_prev)
        PlayerControls.tile(next, 0, R.string.camera_grid_next)
    }

    fun showRetry(enabled: Boolean) {
        retry.isEnabled = enabled
        retry.visible(enabled)
    }

    fun arrange(
        config: Configuration,
        mode: Int,
        dual: Boolean,
    ) {
        val wide =
            PreviewLayoutPolicy.sideBySide(
                config.screenWidthDp,
                config.screenHeightDp,
            ) &&
                !host.isInPictureInPictureMode
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.single(!dual && mode == 1)
        val weight = if (dual || mode == DENSE_GRID) GRID_WEIGHT else 2f
        grid.layoutParams =
            if (wide) {
                LayoutParams(
                    0,
                    MATCH_PARENT,
                    GRID_WEIGHT,
                )
            } else {
                LayoutParams(MATCH_PARENT, 0, weight)
            }
        scroll.layoutParams =
            if (wide) {
                LayoutParams(
                    0,
                    MATCH_PARENT,
                    2f,
                )
            } else {
                LayoutParams(MATCH_PARENT, 0, GRID_WEIGHT)
            }
    }

    fun cancelReveal() {
        scroll.animate().cancel()
        scroll.alpha = 1f
    }

    fun showFocus(
        focus: Boolean,
        resumed: Boolean,
    ) {
        focused = focus
        val inPip = host.isInPictureInPictureMode
        header.visible(!inPip)
        status.visible(!inPip)
        val show = PreviewLayoutPolicy.controls(focus, inPip)
        val reveal = show && scroll.visibility != View.VISIBLE
        cancelReveal()
        scroll.visible(show)
        if (reveal && resumed && ValueAnimator.areAnimatorsEnabled()) {
            scroll.alpha = 0f
            scroll
                .animate()
                .alpha(1f)
                .setDuration(REVEAL_MS)
                .start()
        }
        focusButton.contentDescription =
            host.getString(if (focus) R.string.preview_exit_fullscreen else R.string.preview_fullscreen)
        focusButton.isSelected = focus
    }

    fun buildGrid(
        cameras: List<CameraProfile>,
        selected: Int,
        mode: Int,
        dual: Boolean,
        choose: (Int) -> Unit,
    ) {
        arrange(host.resources.configuration, mode, dual)
        scroll.scrollTo(0, 0)
        gridControls.visible(cameras.size > 1)
        grid.removeAllViews()
        second = null
        secondStatus = null
        val camera = cameras[selected]
        lensToggle.visible(mode == 1 && camera.hasSecondLens())
        lensToggle.setText(if (dual) R.string.single_lens else R.string.dual_lens)
        name.text = camera.name
        modes.forEach { (value, b) ->
            b.isSelected = mode == value
            b.isEnabled = mode != value
        }
        prev.isEnabled = CameraGridPolicy.pageTarget(cameras.size, selected, mode, -1) >= 0
        next.isEnabled = CameraGridPolicy.pageTarget(cameras.size, selected, mode, 1) >= 0
        pip?.visible(mode == 1 && !dual)
        pip?.isEnabled = false
        first = CameraVideoFrame(host)
        if (dual) {
            grid.addView(TextView(host).apply { setText(R.string.lens_first_label) })
            grid.fillHeight(first)
            secondStatus = TextView(host).apply { setText(R.string.second_lens_optional) }.also { grid.addView(it) }
            second = CameraVideoFrame(host).also { grid.fillHeight(it) }
        } else {
            addTiles(cameras, selected, mode, choose)
        }
        showRetry(false)
    }

    private fun addTiles(
        cameras: List<CameraProfile>,
        selected: Int,
        mode: Int,
        choose: (Int) -> Unit,
    ) {
        val cols = if (mode == 1) 1 else 2
        val gap = if (mode == 1) 0 else (pad / SPACING_DIVISOR).coerceAtLeast(1)
        repeat(mode / cols) { r ->
            val row = LinearLayout(host)
            grid.fillHeight(row)
            repeat(cols) { c ->
                val index = CameraGridPolicy.cell(cameras.size, selected, mode, r * cols + c)
                val tile = host.column()
                tile.setBackgroundColor(0xff131d2a.toInt())
                row.addView(tile, LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(gap, gap, gap, gap) })
                when {
                    index == selected -> tile.fillHeight(first)
                    index >= 0 -> {
                        val button = Button(host)
                        button.text = host.getString(R.string.camera_grid_inactive, cameras[index].name)
                        tile.addView(button, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                        PlayerControls.tile(button, 0, 0)
                        button.setOnClickListener { choose(index) }
                    }
                    else ->
                        tile.addView(
                            TextView(host).apply {
                                setText(R.string.camera_grid_empty)
                                gravity = Gravity.CENTER
                            },
                            LayoutParams(MATCH_PARENT, MATCH_PARENT),
                        )
                }
            }
        }
    }
}
