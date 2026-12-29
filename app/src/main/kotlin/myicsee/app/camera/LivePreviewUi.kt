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
    val overlay = PtzOverlay(host, status)
    val back = Button(host)
    val focusButton = Button(host)
    private val visionStop = Button(host).apply { visible(false) }
    val lensToggle = Button(host)
    val wholeSelect = Button(host)
    val firstSelect = Button(host)
    val secondSelect = Button(host)
    val lensControls = LinearLayout(host)
    val retry = Button(host)
    val repair = Button(host)
    val rememberStream = Button(host)
    val restoreStream = Button(host)
    val actions = ViewerActions(host)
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
    val more = Button(host)
    val advanced = host.column()
    val lensHint = TextView(host)
    private val moreHint = TextView(host)
    val firstCaption = TextView(host)
    private var archivePaused = false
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
        layout.setPadding(0, pad, 0, pad)
        controlPanel.setPadding(pad, pad / 2, pad, pad)
        scroll.isVerticalScrollBarEnabled = true
        scroll.isSmoothScrollingEnabled = true
        addHeader()
        layout.fillHeight(overlay.stage)
        overlay.stage.addView(body, 0)
        body.addView(grid)
        body.addView(scroll)
        scroll.addView(controlPanel)
        addRecovery()
        addLensControls()
        addActions()
        addModes()
        layout.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val extra = if (host.isInPictureInPictureMode || focused) 0 else pad
            view.setPadding(bars.left, bars.top + extra, bars.right, bars.bottom + extra)
            header.setPadding(extra, 0, extra, pad / 2)
            insets
        }
    }

    private fun addHeader() {
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(pad, 0, pad, pad / 2)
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
        identity.addView(overlay.badge)
        header.addView(overlay.toggle, LayoutParams(side, side))
        PlayerControls.iconButton(overlay.toggle, R.drawable.ic_ptz, R.string.overlay_show)
        header.addView(visionStop, LayoutParams(side, side))
        header.addView(actions.stop, LayoutParams(WRAP_CONTENT, side))
        actions.stop.apply {
            PlayerControls.style(this, 0, 0)
            PlayerControls.recording(this, true)
            visible(false)
            setSingleLine()
            textSize = 14f
            tooltipText = host.getString(R.string.capture_stop)
        }
        header.addView(focusButton, LayoutParams(side, side))
        PlayerControls.iconButton(focusButton, R.drawable.ic_expand, R.string.preview_fullscreen)
    }

    private fun addLensControls() {
        controlPanel.addView(lensControls)
        lensControls.visible(false)
        lensControls.fillWidth(wholeSelect)
        PlayerControls.tile(wholeSelect, 0, R.string.frame_all)
        wholeSelect.visible(false)
        lensControls.fillWidth(firstSelect)
        lensControls.fillWidth(secondSelect)
        PlayerControls.tile(firstSelect, 0, R.string.lens_select_first)
        PlayerControls.tile(secondSelect, 0, R.string.lens_select_second)
    }

    private fun addRecovery() {
        val buttons = host.column()
        controlPanel.addView(buttons)
        buttons.addPair(retry, repair)
        PlayerControls.style(retry, R.drawable.ic_refresh, R.string.camera_preview_retry, true)
        PlayerControls.tile(repair, R.drawable.ic_quality, R.string.repair_title)
        repair.visible(false)
        showRetry(false)
        buttons.addPair(rememberStream, restoreStream)
        PlayerControls.style(rememberStream, R.drawable.ic_camera, R.string.repair_save, true)
        PlayerControls.tile(restoreStream, R.drawable.ic_refresh, R.string.repair_reset)
        rememberStream.visible(false)
        restoreStream.visible(false)
    }

    private fun addActions() {
        // Keep capture beside PTZ and listening. Never hide the microphone while transmitting.
        controlPanel.addView(LiveLayout.QuickRow(host, control, audio, actions.photo, actions.record))
        LiveLayout.quick(control, R.drawable.ic_ptz, R.string.player_ptz, true)
        LiveLayout.quick(audio, R.drawable.ic_player21_muted, R.string.quick_listen, false)
        audioState(false)
        actions.prepareCapture()
        controlPanel.addView(LiveLayout.QuickRow(host, archive, events, talk, light))
        LiveLayout.quick(archive, R.drawable.ic_archive, R.string.player_archive, false)
        archive.tooltipText = host.getString(R.string.player21_archive_hint)
        LiveLayout.quick(events, R.drawable.ic_events, R.string.my_events, false)
        LiveLayout.quick(talk, R.drawable.ic_mic, R.string.quick_talk, false)
        talk.contentDescription = host.getString(R.string.talk_start)
        LiveLayout.quick(light, R.drawable.ic_bulb, R.string.quick_light, false)
        controlPanel.addView(lensHint)
        LiveLayout.note(lensHint, R.string.player21_lens_limit)
        lensHint.visible(false)
        controlPanel.addPair(lensToggle, quality)
        PlayerControls.tile(lensToggle, R.drawable.ic_camera, 0)
        PlayerControls.tile(quality, R.drawable.ic_quality, R.string.player_quality)
        controlPanel.addPair(actions.replay, actions.zoom)
        PlayerControls.tile(actions.replay, R.drawable.ic_player21_replay, R.string.replay_title)
        actions.replay.tooltipText = host.getString(R.string.player21_replay_hint)
        PlayerControls.tile(actions.zoom, R.drawable.ic_search, R.string.zoom_live)
        controlPanel.addView(more)
        PlayerControls.tile(more, R.drawable.ic_more, R.string.player21_advanced)
        controlPanel.addView(moreHint)
        LiveLayout.note(moreHint, R.string.player21_hint)
        controlPanel.addView(advanced)
        more.setOnClickListener { expandActions(advanced.visibility != View.VISIBLE) }
        expandActions(false)
        PlayerControls.heading(advanced, R.string.player21_analytics)
        advanced.addPair(actions.detect, ai)
        PlayerControls.tile(actions.detect, R.drawable.ic_motion, R.string.vision_phone)
        PlayerControls.tile(ai, R.drawable.ic_person, R.string.player_ai)
        advanced.addView(zones)
        PlayerControls.tile(zones, R.drawable.ic_zone, R.string.player_zones)
        PlayerControls.heading(advanced, R.string.player21_image)
        advanced.addView(actions.widget)
        PlayerControls.tile(actions.widget, R.drawable.ic_camera, R.string.widget_button)
        pip?.let {
            advanced.addView(it)
            PlayerControls.tile(it, R.drawable.ic_pip, R.string.camera_pip)
            it.isEnabled = false
        }
        PlayerControls.heading(advanced, R.string.player21_service)
        advanced.addView(actions.capabilities)
        PlayerControls.tile(actions.capabilities, R.drawable.ic_wifi, R.string.cap_title)
        advanced.addView(actions.options)
        PlayerControls.tile(actions.options, R.drawable.ic_events, R.string.view_options)
        advanced.addView(settings)
        PlayerControls.tile(settings, R.drawable.ic_settings, R.string.player_settings)
        actions.attachStats(advanced)
    }

    private fun expandActions(show: Boolean) {
        advanced.visible(show)
        moreHint.visible(!show)
        more.setText(if (show) R.string.player21_collapse else R.string.player21_advanced)
        more.stateDescription = host.getString(if (show) R.string.player21_more_open else R.string.player21_more_closed)
        more.contentDescription =
            if (show) more.text else host.getString(R.string.player21_advanced) + ". " + moreHint.text
        if (show) {
            scroll.post {
                if (advanced.isShown && controlPanel.parent === scroll) {
                    scroll.smoothScrollTo(0, more.top.coerceAtLeast(0))
                }
            }
        }
    }

    fun collapseActions(): Boolean {
        if (advanced.visibility != View.VISIBLE || controlPanel.parent !== scroll) return false
        expandActions(false)
        if (!scroll.isInTouchMode) more.requestFocus()
        scroll.smoothScrollTo(0, 0)
        return true
    }

    private fun addModes() {
        advanced.addView(gridControls)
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

    val overlayAvailable get() = focused && !host.isInPictureInPictureMode

    fun showRetry(enabled: Boolean, fromArchive: Boolean = false) {
        archivePaused = enabled && (fromArchive || archivePaused)
        retry.setText(if (archivePaused) R.string.player21_play else R.string.camera_preview_retry)
        retry.isEnabled = enabled
        retry.visible(enabled)
        if (enabled && fromArchive && !scroll.isInTouchMode) retry.requestFocus()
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
        body.single(mode == 1)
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
        overlay.focus(focus && !inPip)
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
        expandActions(false)
        scroll.scrollTo(0, 0)
        gridControls.visible(cameras.size > 1)
        grid.removeAllViews()
        second = null
        secondStatus = null
        val camera = cameras[selected]
        lensToggle.visible(mode == 1)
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
            grid.addView(firstCaption)
            LiveLayout.lensCaption(firstCaption, R.string.player21_lens1)
            grid.fillHeight(first)
            secondStatus = TextView(host).apply {
                LiveLayout.lensCaption(this, R.string.player21_lens2)
            }.also { grid.addView(it) }
            second = CameraVideoFrame(host).also { grid.fillHeight(it) }
        } else {
            addTiles(cameras, selected, mode, choose)
        }
        first.visionStop = visionStop
        second?.visionStop = visionStop
        body.bindFrames(first, second)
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

internal fun LivePreviewUi.presentRegion(
    region: FrameRegion,
    visible: Boolean,
) {
    lensToggle.contentDescription = null
    lensToggle.setText(
        when {
            !region.split -> R.string.frame_choose
            region.stacked -> R.string.frame_stacked
            else -> R.string.frame_side_by_side
        },
    )
    lensControls.visible(visible && region.split)
    wholeSelect.visible(region.split)
    wholeSelect.isSelected = !region.cropped
    firstSelect.isEnabled = true
    secondSelect.isEnabled = true
    firstSelect.isSelected = region == region.half(false)
    secondSelect.isSelected = region == region.half(true)
    firstSelect.setText(if (region.stacked) R.string.frame_top else R.string.frame_left)
    secondSelect.setText(if (region.stacked) R.string.frame_bottom else R.string.frame_right)
}

internal fun LivePreviewUi.presentLenses(
    dual: Boolean,
    full: Boolean,
    index: Int,
    firstReady: Boolean,
    secondReady: Boolean,
) {
    val visible = dual && full
    lensToggle.contentDescription =
        layout.context.getString(if (dual) R.string.live_lens_only else R.string.live_lens_both, index + 1)
    lensToggle.text = if (dual) layout.context.getString(R.string.player21_single, index + 1)
        else layout.context.getString(R.string.player21_both)
    wholeSelect.visible(false)
    lensControls.visible(visible)
    firstSelect.isEnabled = visible && firstReady && index != 0
    secondSelect.isEnabled = visible && secondReady && index != 1
    firstSelect.isSelected = index == 0
    secondSelect.isSelected = index == 1
    firstSelect.setText(R.string.player21_lens1)
    secondSelect.setText(R.string.player21_lens2)
    firstCaption.setTextColor(if (index == 0) LiveLayout.ACCENT else LiveLayout.SUBTLE)
    secondStatus?.setTextColor(if (index == 1) LiveLayout.ACCENT else LiveLayout.SUBTLE)
}

internal fun LivePreviewUi.deviceControls(
    device: Boolean,
    dual: Boolean,
) {
    lensHint.visible(!device)
    light.isEnabled = device
    ai.isEnabled = device
    talk.isEnabled = device
    light.contentDescription = layout.context.getString(if (dual) R.string.player_lens_light else R.string.player_light)
    ai.setText(if (dual) R.string.player_lens_ai else R.string.player_ai)
}

internal fun LivePreviewUi.panControls(
    available: Boolean,
    rendered: Boolean,
) {
    control.visible(available)
    control.isEnabled = available && rendered
    overlay.toggle.visible(overlayAvailable && available)
    overlay.toggle.isEnabled = control.isEnabled
}
