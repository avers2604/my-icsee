package myicsee.app.camera

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import myicsee.app.R

/** One consented SDK session. The activity intent and saved state carry no login or serial. */
internal class SdkCameraActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val root by lazy { column() }
    private val status by lazy { note("") }
    private val video by lazy { FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) } }
    private val controls by lazy { column() }
    private val scroll by lazy { ScrollView(this).apply { addView(controls) } }
    private val surface by lazy { LinearLayout(this) }
    private val remote by lazy { intent.getBooleanExtra(SdkEntry.REMOTE, false) }
    private lateinit var camera: CameraProfile
    private var session: SdkSession? = null
    private var media: SdkMedia? = null
    private var ptz: SdkPtz? = null
    private var settings: SdkSettings? = null
    private var events: SdkEvents? = null
    private var credentials: ControlFields? = null
    private var network: Network? = null
    private var selection = 0
    private var command = CameraCommand.CONFIGURE
    private var lensLink: SdkLensRoute? = null
    private var quickLogin = false
    private var verifiedRevision: String? = null
    private var interrupted = false
    private var pausedArchive: ArchiveCue? = null
    private var playingChannel = -1
    private var switchPrompt: AlertDialog? = null
    private var switcher: Button? = null
    private var observed = false
    private var foreground = false
    private var connected = false
    private var mic: Button? = null
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        mic?.isEnabled = !allowed
        mic?.setText(if (allowed) R.string.sdk24_mic_ok else R.string.sdk24_mic)
    }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(net: Network) {
            if (session != null && net == network) failure(R.string.sdk24_route)
        }
        override fun onAvailable(net: Network) {
            if (session != null && net != network) failure(R.string.sdk24_route)
        }
        override fun onLinkPropertiesChanged(net: Network, lp: android.net.LinkProperties) = checkRoute(net)
        override fun onCapabilitiesChanged(net: Network, caps: android.net.NetworkCapabilities) = checkRoute(net)
        private fun checkRoute(net: Network) {
            if (session != null && net == network && network != route()) failure(R.string.sdk24_route)
        }
    }

    private fun dp(value: Int) = LiveLayout.dp(this, value)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun note(value: String) = TextView(this).apply {
        text = value
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }
    private fun button(label: Int, click: () -> Unit) = Button(this).apply {
        isAllCaps = false
        filterTouchesWhenObscured = true
        PlayerControls.style(this, 0, label, label == R.string.sdk24_start || label == R.string.camera26_resume)
        minHeight = dp(48)
        setOnClickListener { if (this@SdkCameraActivity.foreground && !isFinishing) click() }
    }

    private fun route(): Network? =
        if (remote) {
            if (CloudProvider.AVAILABLE && CloudRouter.online(this) &&
                !HomeVpn.selected(this, camera.id) && CameraReachability.network(this, camera) == null
            ) cm?.activeNetwork else null
        } else SdkEntry.direct(this, camera)

    private fun current() = foreground && !isFinishing && !isDestroyed &&
        session != null && network != null && network == route()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || (remote && !CloudProvider.AVAILABLE)) {
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        camera = CameraVault(this).read(intent.getStringExtra(CloudRouter.ID)) ?: run { finish(); return }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), 0)
            addView(button(R.string.cloud_close) { finish() }.apply {
                PlayerControls.iconButton(this, R.drawable.ic_back, R.string.nav_back)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(note(camera.name).apply { textSize = 18f; maxLines = 1 }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        if (!remote) {
            switcher = button(R.string.sdk25_select) { }.apply {
                visibility = View.GONE
                header.addView(this)
            }
        }
        root.addView(header)
        LiveLayout.status(status)
        root.addView(status)
        root.addView(surface, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        surface.addView(video)
        surface.addView(scroll)
        controls.setPadding(dp(10), 0, dp(10), dp(14))
        fit()
        setContentView(root)
        val requested = intent.getStringExtra(SdkEntry.COMMAND)
        command = if (remote) CameraCommand.VIDEO else CameraCommand.entries.firstOrNull { it.name == requested }
            ?: CameraCommand.CONNECTION
        if (intent.hasExtra(SdkEntry.LENS) || intent.hasExtra(SdkEntry.STAMP)) {
            if (remote) return finish()
            val lens = intent.getIntExtra(SdkEntry.LENS, -1)
            lensLink = SdkLensLinks.resolve(this, camera, route(), lens, command)
                ?.takeIf { it.stamp == intent.getStringExtra(SdkEntry.STAMP) } ?: return finish()
        }
        if (command == CameraCommand.ARCHIVE && intent.hasExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY)) {
            pausedArchive = ArchiveCue.from(
                intent.getLongExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY, -1L),
                intent.getIntExtra(EventArchiveLink.SECOND_OF_DAY, -1),
                intent.getIntExtra(CameraPreviewActivity.EXTRA_ARCHIVE_CHANNEL, -1),
            ) ?: return finish()
        }
        if (remote) {
            status.setText(R.string.cloud_connecting)
        } else {
            prepareAction()
        }
    }

    private fun requestedChannel() = lensLink?.target ?: SdkRecent.read(this, camera.id)

    private fun authorized(recent: SdkRecent, network: Network?): Boolean {
        if (DvripLightingClient.needsReview(this, camera.host())) return false
        val link = lensLink ?: return SdkAccess.allowed(this, camera.id, recent, network)
        val check = if (command == CameraCommand.PAN) CameraCommand.PAN else CameraCommand.ARCHIVE
        return link.target == recent && SdkLensLinks.resolve(this, camera, network, link.lens, check) == link
    }

    private fun prepareAction() {
        controls.removeAllViews()
        scroll.scrollTo(0, 0)
        val recent = requestedChannel()
        quickLogin = command != CameraCommand.CONNECTION &&
            authorized(recent, route()) && route() != null &&
            DvripFeedback.status(this, camera.host()) == null &&
            (command != CameraCommand.TALK || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        if (quickLogin) status.setText(R.string.sdk24_connecting) else showForm()
    }

    private fun useSaved() {
        quickLogin = false
        val recent = requestedChannel()
        val vault = CameraVault(this)
        val current = vault.read(camera.id)
        val revision = vault.controlRevision(camera.id)
        if (current == null || current.host() != camera.host()) {
            finish()
            return
        }
        camera = current
        val login = vault.verifiedControlLogin(current) ?: return showForm()
        val endpoint = SdkEntry.device(current.host(), recent.port.toString())
        if (endpoint == null || revision == null || !authorized(recent, route()) ||
            !ControlFields.valid(login.user, login.password) || route() == null ||
            DvripFeedback.status(this, camera.host()) != null || revision != vault.controlRevision(camera.id)
        ) return showForm()
        verifiedRevision = revision
        connect(endpoint, recent.channel, login.user, login.password, false, false)
    }

    private fun showForm() {
        status.text = getString(if (route() != null) R.string.camera26_configure else R.string.sdk24_route)
        controls.addView(note(getString(R.string.sdk24_disclosure)))
        val access = CameraVault.controlAccess(this, camera)
        val fields = ControlFields(this, camera, access.profile)
        fields.protectControl(access.unreadable, confirmGuest = true)
        credentials = fields
        controls.addView(fields)
        fun input(label: Int, initial: String, digits: Int): EditText {
            controls.addView(note(getString(label)))
            return EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(digits))
                isSaveEnabled = false
                contentDescription = getString(label)
                setText(initial)
                controls.addView(this)
            }
        }
        val last = requestedChannel()
        val port = input(R.string.sdk24_port, last.port.toString(), 5)
        val source = input(R.string.cloud_channel, (last.channel + 1).toString(), 2)
        lensLink?.let { link ->
            port.isEnabled = false
            source.isEnabled = false
            controls.addView(note(getString(R.string.route29_pair, link.lens + 1, last.channel + 1)))
        }
        controls.addView(note(getString(R.string.sdk25_pick_hint)))
        val reuse = android.widget.CheckBox(this).apply {
            isSaveEnabled = false
            isChecked = authorized(last, route())
            setText(R.string.camera26_reuse)
            minHeight = dp(48)
            setOnClickListener {
                if (!isChecked) SdkAccess.clear(this@SdkCameraActivity, camera.id)
            }
        }
        fields.onReset { reuse.isChecked = false }
        fields.useSeparateConsent { reuse.isChecked = false }
        port.doAfterTextChanged { reuse.isChecked = false }
        source.doAfterTextChanged { reuse.isChecked = false }
        controls.addView(reuse)
        controls.addView(note(getString(R.string.camera26_consent)))
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mic = button(R.string.sdk24_mic) { micPermission.launch(Manifest.permission.RECORD_AUDIO) }
            controls.addView(mic)
        }
        val start = button(R.string.sdk24_start) {
            if (session != null || !fields.ready()) return@button
            val endpoint = SdkEntry.device(camera.host(), port.text.toString())
            val channel = SdkEntry.channel(source.text.toString())
            if (endpoint == null || channel == null) {
                status.setText(R.string.sdk24_invalid)
                return@button
            }
            if (route() == null) {
                status.setText(R.string.sdk24_route)
                return@button
            }
            DvripFeedback.status(this, camera.host())?.let { status.text = it; return@button }
            SdkAccess.clear(this, camera.id)
            lensLink = null
            verifiedRevision = null
            val save = reuse.isChecked
            connect(endpoint, channel, fields.user(), fields.password(), save, access.compatible, reuse.isChecked)
        }
        controls.addView(start, MATCH_PARENT, WRAP_CONTENT)
        DvripFeedback.form(controls, camera.host(), start)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (!::camera.isInitialized || isFinishing) return
        if (interrupted) {
            interrupted = false
            status.setText(R.string.camera26_paused)
            controls.removeAllViews()
            controls.addView(button(R.string.camera26_resume) {
                connected = false
                camera = CameraVault(this).read(camera.id) ?: return@button finish()
                prepareAction()
                if (quickLogin) useSaved()
            }, MATCH_PARENT, WRAP_CONTENT)
            fit()
        } else if (quickLogin && session == null && !connected) {
            useSaved()
        } else if (remote && session == null && !connected) {
            val target = CloudRouter.target(this, camera.id) ?: return failure(R.string.cloud_unavailable)
            if (XmSerial.normalize(target.serial) != target.serial || target.channel !in 0 until CloudLink.CHANNELS) {
                return failure(R.string.cloud_invalid)
            }
            connect(target.serial, target.channel, target.user, target.password, false, false)
        }
    }

    private fun connect(device: String, channel: Int, user: String, password: String, remember: Boolean, compat: Boolean, reuse: Boolean = false) {
        if (session != null || connected) return
        if (pausedArchive?.let { it.channel != channel } == true) {
            quickLogin = false
            if (credentials == null) showForm()
            status.text = getString(R.string.camera26_archive_channel, checkNotNull(pausedArchive).channel + 1)
            return
        }
        network = route() ?: return failure(R.string.sdk24_route)
        if (!remote && credentials == null) {
            val recent = requestedChannel()
            if (channel != recent.channel || SdkEntry.device(camera.host(), recent.port.toString()) != device ||
                verifiedRevision != CameraVault(this).controlRevision(camera.id) ||
                !authorized(recent, network)
            ) {
                verifiedRevision = null
                network = null
                return showForm()
            }
        }
        connected = true
        credentials?.clear()
        credentials = null
        controls.removeAllViews()
        status.setText(if (remote) R.string.cloud_connecting else R.string.sdk24_connecting)
        try {
            checkNotNull(cm).registerDefaultNetworkCallback(listener, ui)
            observed = true
        } catch (_: RuntimeException) {
            return failure(R.string.sdk24_route)
        }
        val inputRevision = if (remember) CameraVault(this).controlRevision(camera.id) else null
        var persist: (() -> Unit)? = {
            if (remember) {
                if (inputRevision == null || CameraVault(this).controlRevision(camera.id) != inputRevision ||
                    !CameraVault.rememberControls(this, camera, user, password, compat)
                ) {
                    android.widget.Toast.makeText(this, R.string.save_error, android.widget.Toast.LENGTH_SHORT).show()
                } else if (reuse) {
                    verifiedRevision = CameraVault(this).controlRevision(camera.id)
                }
            }
            if (!remote) DvripLightingClient.confirmSaved(this, camera, user, password)
        }
        val owner = SdkSession(application, camera.host(), device, remote, ::current, { id ->
            persist?.invoke()
            persist = null
            buildPlayer(id, device, channel)
        }, { msg, payload ->
            media?.onResult(msg, payload)
            settings?.onResult(msg, payload)
            events?.onResult(msg, payload)
        }, ::failure)
        session = owner
        owner.connect(user, password)
    }

    private fun buildPlayer(id: Int, device: String, channel: Int) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = getString(if (remote) R.string.sdk24_p2p_status else R.string.sdk24_lan_status, channel + 1)
        selection = 0
        playingChannel = channel
        scroll.scrollTo(0, 0)
        switcher?.apply {
            visibility = View.VISIBLE
            text = getString(R.string.sdk25_channel, channel + 1)
            contentDescription = getString(R.string.sdk25_select) + " · " + text
            setOnClickListener {
                if (current() && switchPrompt?.isShowing != true) chooseChannel(id, device, channel)
            }
        }
        val panels = List(4) { column() }
        val row = LinearLayout(this)
        val labels = listOf(R.string.sdk24_media, R.string.quick23_pan, R.string.sdk24_tools, R.string.my_events)
        val tabs = labels.mapIndexed { i, label ->
            button(label) {
                if (!current()) return@button failure(R.string.sdk24_route)
                if (selection == i) return@button
                if (selection == 0) media?.leavePanel()
                if (selection == 1) ptz?.halt()
                selection = i
                panels.forEachIndexed { n, panel ->
                    panel.visible(n == i)
                    row.getChildAt(n).isSelected = n == i
                    row.getChildAt(n).alpha = if (n == i) 1f else .72f
                }
                ptz?.video(if (selection == 1) video else null)
                scroll.scrollTo(0, 0)
            }.apply {
                isSelected = i == 0
                alpha = if (i == 0) 1f else .72f
                row.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    setMargins(dp(2), dp(4), dp(2), dp(6))
                })
            }
        }
        tabs.first().contentDescription = getString(labels.first())
        val tabBar = HorizontalScrollView(this).apply { addView(row) }
        tabs.forEach { tab ->
            tab.setOnFocusChangeListener { _, focused ->
                if (focused) tabBar.smoothScrollTo(tab.left, 0)
            }
        }
        controls.addView(tabBar)
        panels.forEachIndexed { n, panel -> panel.visible(n == 0); controls.addView(panel) }
        val history = if (remote) null else device.substringAfterLast(':').toIntOrNull()?.let {
            CapabilityHistory.begin(this, camera, true, it)
        }
        val player = SdkMedia(this, id, device, channel, panels[0], video, {
            if (!remote && current()) {
                device.substringAfterLast(':').toIntOrNull()?.let { port ->
                    if (selection == 1) ptz?.video(video)
                    val recent = SdkRecent(port, channel)
                    history?.note(ObservedFeature.VIDEO, channel)
                    recent.remember(this, camera.id)
                    SdkAccess.verified(this, camera.id, recent, verifiedRevision, network)
                }
            }
        }) { ptz?.halt() }
        media = player
        player.onArchiveFrame = {
            if (current() && media === player) history?.note(ObservedFeature.PLAYBACK, channel)
        }
        if (!remote && camera.hasSecondLens()) {
            val target = SdkRecent(device.substringAfterLast(':').toInt(), channel)
            panels[0].addView(button(R.string.route29_link) {
                if (switchPrompt?.isShowing != true) {
                    switchPrompt = SdkLensLinks.choose(this, camera, target) {
                        current() && selection == 0 && media === player && player.hasLiveVideo &&
                            !player.busy && ptz?.stopping != true && verifiedRevision != null &&
                            verifiedRevision == CameraVault(this).controlRevision(camera.id)
                    }
                }
            }, MATCH_PARENT, WRAP_CONTENT)
        }
        ptz = SdkPtz(this, panels[1], camera.id, device, channel) { current() && media?.hasLiveVideo == true }
        settings = SdkSettings(this, id, device, channel, panels[2]) { current() }
        settings?.onRead = { section ->
            val feature = when (section) {
                SdkSection.SYSTEM -> ObservedFeature.SYSTEM
                SdkSection.CAPABILITIES, SdkSection.CHANNEL -> ObservedFeature.ABILITIES
                SdkSection.LIGHT -> ObservedFeature.LIGHT
                SdkSection.TRACK -> ObservedFeature.TRACK
                SdkSection.PERSON -> ObservedFeature.PERSON
                SdkSection.MOTION -> ObservedFeature.MOTION
                SdkSection.NIGHT -> ObservedFeature.NIGHT
                SdkSection.STORAGE -> ObservedFeature.STORAGE
                SdkSection.IMAGE -> ObservedFeature.IMAGE
                SdkSection.STREAMS -> ObservedFeature.STREAMS
                SdkSection.RECORD -> ObservedFeature.RECORD
                SdkSection.SPEAKER -> ObservedFeature.SOUND
                SdkSection.MIC, SdkSection.MIC_ALT -> ObservedFeature.MICROPHONE
                SdkSection.OVERLAYS -> ObservedFeature.OVERLAYS
                else -> null
            }
            if (feature != null && current() && media === player) {
                history?.note(feature, channel.takeUnless { section.global && section != SdkSection.CHANNEL })
            }
        }
        events = SdkEvents(this, id, device, channel, panels[3]) { at ->
            if (current() && media === player && selection == 3) {
                tabs.first().performClick()
                tabBar.scrollTo(0, 0)
                if (selection == 0 && media === player) player.searchEvent(at)
            }
        }
        fit()
        ptz?.show()
        ptz?.video(if (selection == 1) video else null)
        settings?.show()
        events?.show()
        video.post {
            if (current() && media === player) {
                runCatching {
                    val action = command
                    player.show(action == CameraCommand.ARCHIVE, pausedArchive?.at)
                    pausedArchive = null
                    command = CameraCommand.VIDEO
                    when (action) {
                        CameraCommand.ARCHIVE -> Unit
                        CameraCommand.PAN -> tabs[1].performClick()
                        CameraCommand.EVENTS -> tabs[3].performClick()
                        CameraCommand.CONFIGURE, CameraCommand.CONNECTION, CameraCommand.LIGHT -> {
                            tabs[2].performClick()
                            if (action == CameraCommand.LIGHT) settings?.openLight()
                        }
                        CameraCommand.TALK -> status.setText(R.string.camera26_talk)
                        CameraCommand.VIDEO -> Unit
                    }
                    tabBar.post { if (media === player) tabBar.scrollTo(tabs[selection].left, 0) }
                }.onFailure { failure(R.string.sdk24_unavailable) }
            }
        }
    }

    private fun chooseChannel(id: Int, device: String, channel: Int) {
        ptz?.halt()
        if (settings?.busy == true || media?.busy == true || ptz?.stopping == true) {
            android.widget.Toast.makeText(this, R.string.sdk25_wait, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(2))
            isSaveEnabled = false
            contentDescription = getString(R.string.cloud_channel)
            setText((channel + 1).toString())
            selectAll()
        }
        val popup = AlertDialog.Builder(this).setTitle(R.string.sdk25_select)
            .setMessage(R.string.sdk25_channel_note).setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sdk25_switch, null).create()
        switchPrompt = popup
        popup.setOnDismissListener { if (switchPrompt === popup) switchPrompt = null }
        popup.show()
        popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (popup !== switchPrompt || !current()) return@setOnClickListener
            val target = SdkEntry.channel(input.text.toString())
            if (target == null) {
                input.error = getString(R.string.cloud_channel)
                return@setOnClickListener
            }
            if (channel == target) return@setOnClickListener popup.dismiss()
            if (!SdkRecent.canSwitch(channel, target, settings?.busy == true || media?.busy == true,
                    ptz?.stopping == true, current())) {
                input.error = getString(R.string.sdk25_wait)
                return@setOnClickListener
            }
            popup.dismiss()
            lensLink = null
            releaseControls()
            controls.removeAllViews()
            if (!current()) return@setOnClickListener failure(R.string.sdk24_route)
            runCatching { buildPlayer(id, device, target) }.onFailure { failure(R.string.sdk24_unavailable) }
        }
    }

    private fun fit() {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        surface.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        video.visible(media != null)
        video.layoutParams = if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1.3f)
            else LinearLayout.LayoutParams(MATCH_PARENT, 0, .85f)
        scroll.layoutParams = if (wide) LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
            else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.15f)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ptz?.halt()
        if (::camera.isInitialized) fit()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Android can split the video and the directional pad into separate one-pointer streams.
        if (selection == 1 && event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            ptz?.halt()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) ptz?.halt()
    }

    private fun failure(reason: Int) {
        if (!remote && reason != R.string.sdk24_route) SdkAccess.clear(this, camera.id)
        verifiedRevision = null
        stop()
        status.setText(reason)
        controls.removeAllViews()
        controls.addView(note(getString(R.string.sdk24_recover)))
        if (!remote) {
            controls.addView(button(R.string.sdk25_adjust) {
                connected = false
                controls.removeAllViews()
                scroll.scrollTo(0, 0)
                showForm()
            })
        }
        controls.addView(button(R.string.cloud_close) { finish() })
        fit()
    }

    private fun stop() {
        val old = session
        session = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (observed) runCatching { cm?.unregisterNetworkCallback(listener) }
        observed = false
        network = null
        releaseControls()
        runCatching { old?.close() }
    }

    private fun releaseControls() {
        switchPrompt?.dismiss()
        switchPrompt = null
        switcher?.setOnClickListener(null)
        switcher?.visibility = View.GONE
        listOf(ptz, media, settings, events).forEach { unit -> runCatching { unit?.close() } }
        ptz = null
        media = null
        settings = null
        events = null
    }

    override fun onPause() {
        foreground = false
        if (session != null) {
            interrupted = !remote && !isFinishing
            if (interrupted && media != null) {
                pausedArchive = media?.archiveCursor?.takeIf { selection == 0 }?.let { ArchiveCue(it, playingChannel) }
                command = when {
                    selection == 1 -> CameraCommand.PAN
                    selection == 2 -> CameraCommand.CONFIGURE
                    selection == 3 -> CameraCommand.EVENTS
                    pausedArchive != null -> CameraCommand.ARCHIVE
                    else -> CameraCommand.VIDEO
                }
            }
            verifiedRevision = null
            stop()
            if (remote) finish()
        }
        super.onPause()
    }

    override fun onDestroy() {
        credentials?.clear()
        stop()
        super.onDestroy()
    }
}
