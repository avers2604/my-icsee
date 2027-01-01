package myicsee.app.camera

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.basic.G
import com.lib.FunSDK
import com.lib.MsgContent
import com.lib.SDKCONST
import com.manager.device.DeviceManager
import com.manager.device.media.MediaManager
import com.manager.device.media.TalkManager
import com.manager.device.media.attribute.PlayerAttribute
import com.manager.device.media.monitor.MonitorManager
import com.manager.device.media.playback.DevRecordManager
import com.xmgl.vrsoft.VRSoftDefine.XMTwoLensesDrawMode as Draw
import com.xmgl.vrsoft.VRSoftDefine.XMTwoLensesScreen as Screen
import myicsee.app.R
import java.time.LocalDateTime

/** One surface and one decoder. Old callbacks cannot revive a previous stream, lens or microphone. */
internal class SdkMedia(
    private val host: Activity,
    private val receiver: Int,
    private val device: String,
    private val channel: Int,
    private val box: LinearLayout,
    private val video: FrameLayout,
    private val firstVideo: () -> Unit,
    private val liveLost: () -> Unit,
) : AutoCloseable {
    var onArchiveFrame: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaManager<*, *>? = null
    private var closed = false
    private var ready = false
    private var muted = true
    private var paused = false
    private var extra = true
    private var verified = false
    private var lastSeek = 0
    private var speed = 0
    private var lastSearch: LocalDateTime? = null
    val archiveCursor get() = playing?.from ?: lastSearch
    private var pending: SdkMediaRange? = null
    private var preview = false
    @Volatile private var daySearch = false
    private val shots = ArchiveShots()
    private var timeline: SdkArchiveTimeline? = null
    private val selector = FrameLayout(host)
    private val previewLimit = Runnable {
        if (!closed && preview && playing != null) {
            reset()
            status.text = archiveEndLabel()
            render()
        }
    }
    val busy get() = files.recording || files.downloading || files.finishing || files.takingPhoto || talking
    private lateinit var position: Button
    private lateinit var playbackSpeed: Button
    private lateinit var previous: Button
    private lateinit var following: Button
    private var talking = false
    val hasLiveVideo: Boolean get() = !closed && ready && playing == null && player is MonitorManager
    private var fullDuplex = false
    private var voiceId = 0
    private var session = 0
    private var dialog: Dialog? = null
    @Volatile private var search: LocalDateTime? = null
    private var playing: SdkMediaRange? = null
    private val files = SdkMediaFiles(host) { if (!closed) render() }
    private val status = TextView(host)
    private lateinit var quality: Button
    private lateinit var lens: Button
    private lateinit var talk: Button
    private lateinit var sound: Button
    private lateinit var photo: Button
    private lateinit var record: Button
    private lateinit var history: Button
    private lateinit var excerpt: Button
    private lateinit var download: Button
    private lateinit var toggle: Button
    private val deadline = Runnable { fail() }
    private val voiceDeadline = Runnable { stopTalk() }
    private val voiceGuard = object : Runnable {
        override fun run() {
            if (!talking) return
            if (!allowMicrophone(active(), hasLiveVideo, permitted(), host.hasWindowFocus())) stopTalk()
            else main.postDelayed(this, 500)
        }
    }

    fun show(archiveOnly: Boolean = false, cursor: LocalDateTime? = null) {
        check(!closed && !::quality.isInitialized)
        val gap = LiveLayout.dp(host, 8)
        status.setPadding(gap, gap, gap, gap)
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        box.addView(status, MATCH_PARENT, WRAP_CONTENT)
        row {
            previous = action(R.string.sdk25_prev_hour) { shift(-1) }
            following = action(R.string.sdk25_next_hour) { shift(1) }
        }
        row {
            quality = action(R.string.sdk24m_main) {
                if (player is MonitorManager) extra = !extra
                startLive()
            }
            history = action(R.string.sdk24m_history) { openArchive() }
        }
        box.addView(selector, MATCH_PARENT, WRAP_CONTENT)
        row {
            sound = action(R.string.quick_listen) {
                val current = player ?: return@action
                if (muted) current.openVoiceBySound() else current.closeVoiceBySound()
                muted = !muted
                render()
            }
            talk = action(R.string.quick_talk) { if (talking) stopTalk() else consent() }
        }
        row {
            photo = action(R.string.capture_photo) {
                files.photo(requireNotNull(player).playHandle)
                render()
            }
            record = action(R.string.capture_video) {
                if (files.recording) files.stop() else requestRecording()
            }
        }
        row {
            lens = action(R.string.sdk24m_frame) { chooseLayout() }
            toggle = action(R.string.sdk24m_pause) {
                val current = player ?: return@action
                if (paused) current.rePlay() else current.pausePlay()
                paused = !paused
                render()
            }
        }
        row {
            position = action(R.string.sdk25_position) { positionPicker() }
            playbackSpeed = action(R.string.sdk25_speed) { chooseSpeed() }
        }
        row {
            excerpt = action(R.string.arc28_range) { confirmDownload(true) }
            download = action(R.string.sdk24m_download) {
                if (files.downloading) files.cancelDownload() else confirmDownload()
            }
        }
        when {
            archiveOnly && cursor != null -> find(cursor)
            archiveOnly -> openArchive()
            else -> startLive()
        }
    }

    private fun row(build: LinearLayout.() -> Unit) {
        val row = LinearLayout(host)
        row.orientation = LinearLayout.HORIZONTAL
        box.addView(row, MATCH_PARENT, WRAP_CONTENT)
        row.build()
    }

    private fun LinearLayout.action(label: Int, run: () -> Unit): Button {
        val button = Button(host)
        val gap = LiveLayout.dp(host, 3)
        addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(gap, gap, gap, gap) })
        PlayerControls.style(button, 0, label)
        button.filterTouchesWhenObscured = true
        button.setOnClickListener {
            if (button.isEnabled && active()) runCatching(run).onFailure { notice(R.string.sdk24m_error) }
        }
        return button
    }

    private fun active() = !closed && !host.isFinishing && !host.isDestroyed && box.isShown
    private fun notice(label: Int) = Toast.makeText(host, label, Toast.LENGTH_SHORT).show()

    private fun render() {
        if (closed) return
        val live = player is MonitorManager
        val idle = !files.recording && !talking && !files.downloading
        quality.isEnabled = !busy
        quality.setText(when {
            player == null && lastSearch == null -> R.string.sdk25_retry_video
            !live -> R.string.sdk24m_live
            extra -> R.string.sdk24m_main
            else -> R.string.sdk24m_extra
        })
        lens.isEnabled = ready && idle
        sound.isEnabled = ready && !talking
        sound.isSelected = !muted
        sound.setText(if (muted) R.string.quick_listen else R.string.sdk24m_mute)
        talk.isEnabled = talking || (live && ready && !files.recording)
        talk.setText(if (talking) R.string.sdk24m_stop_talk else R.string.quick_talk)
        talk.isSelected = talking
        photo.isEnabled = !preview && ready && !files.takingPhoto
        record.isEnabled = files.recording || (!preview && ready && !paused && !files.finishing && idle)
        record.isSelected = files.recording
        record.setText(when {
            files.recording -> R.string.capture_stop
            files.finishing -> R.string.capture_wait
            live -> R.string.capture_video
            else -> R.string.sdk24m_clip
        })
        history.isEnabled = !busy && search == null
        history.setText(if (lastSearch == null) R.string.sdk24m_history else R.string.sdk26a_clock)
        timeline?.allow(!busy && search == null && (playing == null || ready))
        toggle.visibility = if (live || !ready || preview) View.GONE else View.VISIBLE
        toggle.isEnabled = ready && idle
        toggle.setText(if (paused) R.string.sdk24m_resume else R.string.sdk24m_pause)
        val archive = playing
        val showTools = archive != null && ready && !live && !preview
        listOf(position, playbackSpeed).forEach {
            it.visibility = if (showTools) View.VISIBLE else View.GONE
            it.isEnabled = SdkPlayback.canMove(ready, paused, busy, showTools)
        }
        if (archive != null && SdkPlayback(archive).lastSecond == 0) position.isEnabled = false
        listOf(previous, following).forEach {
            it.visibility = if (lastSearch != null && !live && !daySearch) View.VISIBLE else View.GONE
            it.isEnabled = !busy && search == null
        }
        download.visibility = if (playing == null || !ready || preview) View.GONE else View.VISIBLE
        download.isEnabled = files.downloading || (ready && idle && !files.finishing)
        excerpt.visibility = download.visibility
        excerpt.isEnabled = !busy && download.isEnabled
        download.setText(if (files.downloading) R.string.sdk24m_cancel_download else R.string.sdk24m_download)
        if (ready) status.text = when {
            files.downloading -> host.getString(R.string.sdk24m_downloading)
            talking -> host.getString(R.string.sdk24m_mic)
            files.recording -> host.getString(R.string.sdk24m_recording)
            live -> host.getString(if (extra) R.string.sdk24m_running_extra else R.string.sdk24m_running_main)
            preview -> host.getString(R.string.sdk26a_previewing, playing?.label())
            else -> playing?.let { clip ->
                val date = clip.from.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy", java.util.Locale.ROOT))
                "$date · ${clip.label()}"
            }
        }
    }

    private fun begin(label: Int) {
        reset()
        status.setText(label)
        main.postDelayed(deadline, 25_000)
    }

    private fun configure(manager: MediaManager<*, *>) {
        player = manager
        manager.setChnId(channel)
        manager.setBtnPlayVisible(false)
        manager.setPlayStateTipsEnable(false)
        manager.saveImageToSysAlbum(false)
    }

    private fun archiveEndLabel(): String {
        val label = host.getString(R.string.sdk24m_end)
        val day = lastSearch?.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy", java.util.Locale.ROOT))
        return if (day == null) label else "$day · $label"
    }

    private fun clearTimeline() {
        timeline?.close()
        timeline = null
        selector.removeAllViews()
    }

    private fun startLive() {
        clearTimeline()
        lastSearch = null
        begin(R.string.sdk24m_loading)
        runCatching {
            val live = DeviceManager.getInstance().createMonitorPlayer(video, device)
            configure(live)
            live.setOnMediaManagerListener(Listener(session))
            live.setStreamType(if (extra) SDKCONST.StreamType.Extra else SDKCONST.StreamType.Main)
            live.startMonitor()
            render()
        }.onFailure { fail() }
    }

    private fun chooseLayout() {
        val current = player ?: return
        val layouts = listOf(
            R.string.sdk24m_both to Draw.FitScreen,
            R.string.sdk24m_top to Draw.TopOnly,
            R.string.sdk24m_bottom to Draw.BottomOnly,
            R.string.sdk24m_left to Draw.LeftOnly,
            R.string.sdk24m_right to Draw.RightOnly,
        )
        dialog = AlertDialog.Builder(host).setTitle(R.string.sdk24m_layout)
            .setItems(layouts.map { host.getString(it.first) }.toTypedArray()) { _, which ->
                if (active() && current === player) runCatching {
                    val mode = layouts[which].second
                    current.setTwoLensesScreen(when (mode) {
                        Draw.LeftOnly -> Screen.ScreenLeftOnly
                        Draw.RightOnly -> Screen.ScreenRightOnly
                        else -> Screen.ScreenDouble
                    })
                    current.setTwoLensesDrawMode(mode)
                    current.reDraw()
                }.onFailure { notice(R.string.sdk24m_error) }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun confirmDownload(partial: Boolean = false) {
        val archive = player as? DevRecordManager ?: return
        val clip = playing ?: return
        // Do not guess which file the user intended when intervals overlap.
        val item = archive.fileDataList.orEmpty().singleOrNull { candidate ->
            val range = SdkMediaRange.original(candidate, channel)
            range != null && range.from <= clip.from && range.to >= clip.to
        } ?: return notice(R.string.sdk24m_no_file)
        val original = SdkMediaRange.original(item, channel) ?: return
        val bytes = G.ObjToBytes(item)
        if (bytes == null || bytes.isEmpty() || bytes.size != G.Sizeof(item)) return notice(R.string.sdk24m_no_file)
        fun submit(selection: ArchiveExcerpt?) {
            if (active() && ready && !busy && player === archive && playing === clip) {
                runCatching { files.download(receiver, device, bytes, selection) }
                    .onFailure { notice(R.string.sdk24m_save_error) }
                render()
            }
        }
        dialog = if (partial) chooseExcerpt(host, original, clip, ::submit)
        else AlertDialog.Builder(host).setTitle(R.string.sdk24m_download)
            .setMessage(host.getString(R.string.sdk24m_file_confirm, original.label()))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.sdk24m_download) { _, _ -> submit(null) }.show()
    }

    private fun requestRecording() {
        val current = player ?: return
        dialog = AlertDialog.Builder(host).setTitle(R.string.capture_video)
            .setMessage(R.string.sdk24m_record_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.capture_video) { _, _ ->
                if (active() && ready && current === player && !talking && !paused) {
                    runCatching { files.start(current.playHandle) }.onFailure { notice(R.string.sdk24m_save_error) }
                    render()
                }
            }.show()
    }

    private fun consent() {
        val live = player as? MonitorManager ?: return
        if (!permitted()) return notice(R.string.talk_denied)
        dialog = AlertDialog.Builder(host).setTitle(R.string.quick_talk)
            .setMessage(R.string.sdk24m_talk_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.sdk24m_send) { _, _ -> startTalk(live, false) }
            .setPositiveButton(R.string.sdk24m_duplex) { _, _ -> startTalk(live, true) }.show().apply {
                getButton(AlertDialog.BUTTON_NEUTRAL).filterTouchesWhenObscured = true
                getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
            }
    }

    private fun permitted() = host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startTalk(live: MonitorManager, duplex: Boolean) {
        if (!active() || player !== live || !ready || !permitted() || files.recording || talking) return
        fullDuplex = duplex
        talking = true
        val voice = ++voiceId
        main.postDelayed(voiceDeadline, 60_000)
        main.postDelayed(voiceGuard, 500)
        runCatching {
            mute()
            live.setTalkType(if (channel == 0) MonitorManager.TALK_TYPE_DEV else MonitorManager.TALK_TYPE_CHN)
            live.setTalkListener(object : TalkManager.OnTalkListener {
                override fun onStartTalkResult(result: Int) {
                    if (result < 0) abort()
                }
                override fun onStopTalkResult(result: Int) = abort()
                override fun onVoiceOperateResult(operation: Int, result: Int) {
                    if (result < 0) abort()
                }
                override fun onTalkDisconnect() = abort()
                private fun abort() {
                    main.post {
                        if (voiceId == voice && live === player && talking) {
                            stopTalk()
                            notice(R.string.sdk24m_voice_lost)
                        }
                    }
                }
            })
            if (duplex) {
                live.startTalkByDoubleDirection(host, true)
            } else {
                live.startTalkByHalfDuplex(host)
                live.uploadTalk(true)
            }
        }.onFailure {
            stopTalk()
            notice(R.string.sdk24m_voice_lost)
        }
        render()
    }

    private fun stopTalk() {
        main.removeCallbacks(voiceDeadline)
        main.removeCallbacks(voiceGuard)
        if (!talking) return
        talking = false
        voiceId++
        (player as? MonitorManager)?.let { live ->
            if (fullDuplex) {
                runCatching { live.doubleDirectionUploadTalk(host, false) }
                runCatching { live.stopTalkByDoubleDirection() }
            } else {
                runCatching { live.uploadTalk(false) }
                runCatching { live.stopTalkByHalfDuplex() }
            }
            runCatching { live.destroyTalk() }
            mute()
        }
        render()
    }

    private fun mute() {
        runCatching { player?.closeVoiceBySound() }
        muted = true
    }

    private fun usable(archive: DevRecordManager, clip: SdkMediaRange) = active() &&
        SdkPlayback.canMove(ready, paused, busy, player === archive && playing === clip)

    private fun positionPicker() {
        val clip = playing ?: return
        val archive = player as? DevRecordManager ?: return
        if (!usable(archive, clip)) return
        val locator = SdkPlayback(clip)
        dialog = locator.picker(host, lastSeek) { offset ->
            if (!usable(archive, clip)) return@picker
            runCatching {
                val (seconds, absolute) = checkNotNull(locator.arguments(offset) { FunSDK.ToTimeType(it) })
                check(archive.seekToTime(seconds, absolute) >= 0)
                lastSeek = offset
            }.onFailure { notice(R.string.sdk25_unsupported) }
        }
    }

    private fun chooseSpeed() {
        val clip = playing ?: return
        val archive = player as? DevRecordManager ?: return
        if (!usable(archive, clip)) return
        val options = listOf(
            R.string.sdk25_slowest, R.string.sdk25_slow, R.string.sdk25_normal,
            R.string.sdk25_fast, R.string.sdk25_fastest,
        ).map { host.getString(it) }.toTypedArray()
        dialog = AlertDialog.Builder(host).setTitle(R.string.sdk25_speed)
            .setSingleChoiceItems(options, speed - SdkPlayback.speeds.first) { d, index ->
                d.dismiss()
                if (usable(archive, clip)) runCatching {
                    val chosen = SdkPlayback.speeds.elementAt(index)
                    check(archive.setPlaySpeed(chosen) >= 0)
                    speed = chosen
                }.onFailure { notice(R.string.sdk25_unsupported) }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    fun openArchive() {
        if (!active() || !::history.isInitialized || busy || search != null) return notice(R.string.sdk25_wait)
        if (lastSearch == null) {
            find(LocalDateTime.now().withMinute(0).withSecond(0).withNano(0))
        } else date()
    }

    fun searchEvent(at: LocalDateTime) {
        if (!active() || !::history.isInitialized || busy) return notice(R.string.sdk25_wait)
        find(at.withNano(0))
    }

    private fun shift(amount: Long) {
        val at = lastSearch ?: return
        if (!busy && search == null) find(at.withMinute(0).withSecond(0).withNano(0).plusHours(amount))
    }

    private fun date() {
        val today = lastSearch ?: LocalDateTime.now()
        dialog = DatePickerDialog(host, { _, year, month, day ->
            if (active()) {
                dialog = TimePickerDialog(host, { _, hour, minute ->
                    if (active()) find(LocalDateTime.of(year, month + 1, day, hour, minute))
                }, today.hour, today.minute, true).apply {
                    setTitle(R.string.sdk24m_clock)
                    show()
                }
            }
        }, today.year, today.monthValue - 1, today.dayOfMonth).apply { show() }
    }

    private fun find(at: LocalDateTime, resume: SdkMediaRange? = null, short: Boolean = false, day: Boolean = false) {
        if (!active() || busy || search != null) return
        clearTimeline()
        begin(R.string.sdk24m_search)
        pending = resume
        preview = short
        lastSearch = at
        daySearch = day
        search = at
        runCatching {
            val archive = DeviceManager.getInstance().createRecordPlayer(video, device, MediaManager.PLAY_DEV_PLAYBACK)
            configure(archive)
            check(archive is DevRecordManager)
            archive.setOnMediaManagerListener(Listener(session))
            archive.setRecordFileType(DevRecordManager.RECORD_TYPE_ALL)
            archive.setRecordStreamType(SDKCONST.StreamType.Main)
            val first = if (daySearch) at.toLocalDate().atStartOfDay() else at.withMinute(0).withSecond(0).withNano(0)
            check(archive.searchFileByTime(
                SdkMediaRange.at(first), SdkMediaRange.at(first.plusHours(if (day) 24L else 1L).minusSeconds(1)),
            ) >= 0)
            render()
        }.onFailure { fail() }
    }

    private fun results(snapshots: List<SdkMediaRange>) {
        val archive = player as? DevRecordManager ?: return
        val at = search ?: return
        search = null
        main.removeCallbacks(deadline)
        val first = if (daySearch) at.toLocalDate().atStartOfDay() else at.withMinute(0).withSecond(0).withNano(0)
        val clips = snapshots.ifEmpty {
            SdkMediaRange.within(archive.fileDataList.orEmpty(), channel, first, daySearch)
        }
        val model = SdkArchiveHour(at, clips, daySearch)
        val hour = at.format(java.time.format.DateTimeFormatter.ofPattern(if (daySearch) "dd.MM.yyyy" else "dd.MM.yyyy HH:00", java.util.Locale.ROOT))
        val title = host.getString(if (daySearch) R.string.arc28_dayname else R.string.sdk25_arch_title, hour)
        status.text = if (clips.isEmpty()) title + " · " + host.getString(R.string.sdk24m_empty) else title
        val requested = pending
        pending = null
        val short = preview
        preview = false
        if (!active()) return
        // Keep the entire hour, including material before the search minute, available for scrubbing.
        val controls = SdkArchiveTimeline(host, channel, model, shots, { time, wholeDay ->
            if (active() && !busy && search == null) find(time, day = wholeDay)
        }) { target, quick ->
            if (active() && !busy && search == null) {
                if (player === archive && playing == null) play(archive, target, quick)
                else find(target.from, target, quick, model.daily)
            }
        }
        timeline = controls
        selector.addView(controls.panel, MATCH_PARENT, WRAP_CONTENT)
        selector.post {
            if (timeline === controls && active()) {
                (box.parent as? View)?.let { parent ->
                    (parent.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
                }
            }
        }
        render()
        if (requested != null) {
            if (model.stillAvailable(requested)) play(archive, requested, short)
            else notice(R.string.sdk26a_missing)
        }
    }

    private fun play(archive: DevRecordManager, clip: SdkMediaRange, short: Boolean) {
        if (!active() || player !== archive || playing != null || busy) return
        status.setText(R.string.sdk24m_loading)
        preview = short
        playing = clip
        main.postDelayed(deadline, 25_000)
        render()
        runCatching {
            check(archive.startPlay(SdkMediaRange.at(clip.from), SdkMediaRange.at(clip.to)) >= 0)
        }.onFailure { fail() }
    }

    private inner class Listener(private val id: Int) : MediaManager.OnRecordManagerListener {
        private fun dispatch(task: () -> Unit) {
            main.post {
                if (!closed && id == session) runCatching(task).onFailure { fail() }
            }
        }
        override fun searchResult(attribute: PlayerAttribute<*>?, data: Any?) {
            // The SDK may recycle response objects. Copy only channel-checked timestamps.
            val at = search ?: return
            val ranges = runCatching {
                val first = if (daySearch) at.toLocalDate().atStartOfDay() else at.withMinute(0).withSecond(0).withNano(0)
                SdkMediaRange.within(data as? List<*> ?: emptyList<Any>(), channel, first, daySearch)
            }.getOrDefault(emptyList())
            dispatch { results(ranges) }
        }
        override fun deleteVideoResult(deviceId: String?, success: Boolean, code: Int) = Unit
        override fun onVideoBufferEnd(attribute: PlayerAttribute<*>?, details: MsgContent?) = dispatch {
            if (search == null && (player is MonitorManager || playing != null)) {
                if (!ready) {
                    mute()
                    if (playing != null && player is DevRecordManager) onArchiveFrame?.invoke()
                    if (preview) {
                        main.postDelayed(previewLimit, 10_000)
                        playing?.let { clip ->
                            shots.capture(video, clip.from, {
                                active() && id == session && ready && preview && playing === clip
                            }) { timeline?.showShots() }
                        }
                    }
                }
                ready = true
                if (!verified && hasLiveVideo) {
                    verified = true
                    firstVideo()
                }
                main.removeCallbacks(deadline)
                render()
            }
        }
        override fun onFailed(attribute: PlayerAttribute<*>?, messageId: Int, errorId: Int) = dispatch { fail() }
        override fun onMediaPlayState(attribute: PlayerAttribute<*>?, state: Int) = dispatch {
            when (state) {
                PlayerAttribute.E_STATE_PAUSE, PlayerAttribute.E_STATE_STOP -> {
                    if (hasLiveVideo) fail() else stopTalk()
                }
                PlayerAttribute.E_STATE_BUFFER, PlayerAttribute.E_STATE_RECONNECT -> {
                    if (hasLiveVideo) {
                        liveLost()
                        ready = false
                        stopTalk()
                        files.stop()
                        mute()
                        status.setText(R.string.sdk24m_loading)
                        main.postDelayed(deadline, 25_000)
                        render()
                    }
                }
                PlayerAttribute.E_STATE_MEDIA_DISCONNECT, PlayerAttribute.E_STATE_NO_BUFFER_TIMEOUT,
                PlayerAttribute.E_NO_VIDEO, PlayerAttribute.E_STATE_CANNOT_PLAY,
                PlayerAttribute.E_STATE_CHN_CAN_NOT_PLAY, PlayerAttribute.E_OPEN_FAILED,
                PlayerAttribute.E_STATE_DATA_ERROR, PlayerAttribute.E_HARDDECODER_FAILURE,
                PlayerAttribute.EE_STATE_FORBID_4G_REMOTE_VIDEO -> fail()
                PlayerAttribute.E_STATE_PLAY_COMPLETED -> {
                    reset()
                    status.text = archiveEndLabel()
                    render()
                }
            }
        }
        override fun onShowRateAndTime(attribute: PlayerAttribute<*>?, show: Boolean, rate: String?, time: Long) = Unit
        override fun onPlayStateClick(view: View?) = Unit
    }

    fun onResult(msg: Message, details: MsgContent?) {
        if (!closed) files.receive(msg.what, msg.arg1, details?.seq, details?.sender)
    }

    private fun fail() {
        if (player is MonitorManager) extra = !extra
        reset()
        status.setText(R.string.sdk24m_error)
        render()
    }

    fun leavePanel() {
        if (closed || !::quality.isInitialized) return
        timeline?.dismiss()
        stopTalk()
        runCatching { dialog?.dismiss() }
        dialog = null
        files.stop()
        files.cancelDownload()
        if (!muted) mute()
        if (search != null || preview) {
            reset()
            status.setText(R.string.sdk24m_cancelled)
        }
        render()
    }

    private fun reset() {
        if (hasLiveVideo) liveLost()
        shots.invalidate()
        session++
        pending = null
        preview = false
        main.removeCallbacks(previewLimit)
        timeline?.dismiss()
        main.removeCallbacks(deadline)
        stopTalk()
        runCatching { dialog?.dismiss() }
        dialog = null
        files.stop()
        files.cancelDownload()
        if (!muted) mute()
        val previous = player
        player = null
        if (previous is DevRecordManager) runCatching { previous.stopSearchFile() }
        runCatching { previous?.stopPlay() }
        runCatching { previous?.destroyPlay() }
        video.removeAllViews()
        search = null
        playing = null
        lastSeek = 0
        speed = 0
        ready = false
        paused = false
    }

    companion object {
        fun allowMicrophone(active: Boolean, live: Boolean, permission: Boolean, focused: Boolean) =
            active && live && permission && focused
    }

    override fun close() {
        if (closed) return
        closed = true
        shots.clear()
        clearTimeline()
        reset()
        main.removeCallbacksAndMessages(null)
    }
}
