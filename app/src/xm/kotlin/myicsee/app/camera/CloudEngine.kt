package myicsee.app.camera

import android.app.Activity
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.widget.FrameLayout
import com.lib.EFUN_ERROR
import com.lib.EUIMSG
import com.lib.FunSDK
import com.lib.IFunSDKResult
import com.lib.MsgContent
import com.lib.SDKCONST
import com.manager.XMFunSDKManager
import com.manager.device.DeviceManager
import com.manager.device.media.MediaManager
import com.manager.device.media.attribute.PlayerAttribute
import com.manager.device.media.monitor.MonitorManager

// FunSDK 4.7.5.3 has process-wide account state. Only the foreground viewer may own it.
internal class CloudEngine : CloudPlayback {
    private var session: XmSession? = null

    override fun start(
        activity: Activity,
        surface: FrameLayout,
        target: CloudTarget,
        notify: (CloudEvent) -> Unit,
    ) {
        check(Looper.myLooper() == Looper.getMainLooper())
        close()
        if (owner != null || activity.isFinishing || activity.isDestroyed) {
            notify(CloudEvent.UNAVAILABLE)
            return
        }
        if (XmSerial.normalize(target.serial) != target.serial || target.channel !in 0 until CloudLink.CHANNELS) {
            notify(CloudEvent.ERROR)
            return
        }
        val next =
            XmSession(surface, target) { event ->
                if (event != CloudEvent.CONNECTING && event != CloudEvent.PLAYING) close()
                notify(event)
            }
        owner = this
        session = next
        next.connect(activity.application)
    }

    override fun close() {
        check(Looper.myLooper() == Looper.getMainLooper())
        session?.dispose()
        session = null
        if (owner === this) owner = null
    }

    private companion object {
        var owner: CloudEngine? = null
    }
}

private class XmSession(
    private var container: FrameLayout?,
    target: CloudTarget,
    private var report: ((CloudEvent) -> Unit)?,
) : IFunSDKResult {
    private val listener = PlaybackListener()
    private val ui = Handler(Looper.getMainLooper())
    private val serial = target.serial
    private val channel = target.channel
    private var pending: CloudTarget? = target
    private var receiver: Int? = null
    private var loginSent = false
    private var monitor: MonitorManager? = null
    private var playing = false
    private val timeout = Runnable { report?.invoke(CloudEvent.UNAVAILABLE) }

    fun connect(app: Application) {
        report?.invoke(CloudEvent.CONNECTING)
        ui.postDelayed(timeout, START_TIMEOUT_MS)
        dispatch {
            // SysInitLocal keeps the device list on this phone. A serial, unlike an IP,
            // still uses XM's remote service. Do not initialize logging or upload a device list.
            if (!initialized) {
                // This is the manifest-based initializer documented by xmcamera/libxmfunsdk.
                @Suppress("DEPRECATION")
                val sdk = XMFunSDKManager.getInstance().initXMCloudPlatform(app)
                check(sdk.isLoadLibrarySuccess)
                sdk.setConnectDevTryAgainNum(0)
                val database = app.noBackupFilesDir.resolve("xm-devices.db")
                check(FunSDK.SysInitLocal(database.absolutePath) >= 0)
                initialized = true
            }
            val id = FunSDK.RegUser(this)
            check(id >= 0)
            receiver = id
            val result = FunSDK.SysGetDevState(id, serial, 0)
            if (result < 0) report?.invoke(failure(result))
        }
    }

    override fun OnFunSDKResult(
        message: Message,
        details: MsgContent?,
    ): Int {
        // Copy values before returning the pooled Message. Never retain error strings or payloads.
        val what = message.what
        val result = message.arg1
        val matches = details?.str.equals(serial, ignoreCase = true)
        dispatch {
            when (what) {
                EUIMSG.SYS_GET_DEV_STATE -> if (matches && !loginSent) login(result)
                EUIMSG.DEV_LOGIN ->
                    if (loginSent && monitor == null) {
                        if (result == 0) play() else report?.invoke(failure(result))
                    }
                EUIMSG.ON_DEV_DISCONNECT, EUIMSG.DEV_ON_DISCONNECT ->
                    if (matches) report?.invoke(CloudEvent.UNAVAILABLE)
            }
        }
        return 0
    }

    private fun login(state: Int) {
        if (state <= 0) {
            report?.invoke(
                if (state == SDKCONST.EFunDevState.NotAllowed) CloudEvent.DENIED else CloudEvent.UNAVAILABLE,
            )
            return
        }
        val request = checkNotNull(pending)
        pending = null
        loginSent = true
        val result = FunSDK.DevLogin(checkNotNull(receiver), serial, request.user, request.password, 0)
        if (result < 0) report?.invoke(failure(result))
    }

    private fun play() {
        val player = DeviceManager.getInstance().createMonitorPlayer(checkNotNull(container), serial)
        monitor = player
        player.setOnMediaManagerListener(listener)
        player.setChnId(channel)
        player.setStreamType(SDKCONST.StreamType.Extra)
        player.setBtnPlayVisible(false)
        player.setPlayStateTipsEnable(false)
        player.startMonitor()
    }

    private inner class PlaybackListener : MediaManager.OnMediaManagerListener {
        override fun onVideoBufferEnd(
            attribute: PlayerAttribute<*>?,
            details: MsgContent?,
        ) = dispatch {
            if (!playing) {
                playing = true
                ui.removeCallbacks(timeout)
                report?.invoke(CloudEvent.PLAYING)
            }
        }

        override fun onFailed(
            attribute: PlayerAttribute<*>?,
            messageId: Int,
            errorId: Int,
        ) = dispatch { report?.invoke(failure(errorId)) }

        override fun onMediaPlayState(
            attribute: PlayerAttribute<*>?,
            state: Int,
        ) = dispatch {
            when (state) {
                PlayerAttribute.E_STATE_MEDIA_DISCONNECT,
                PlayerAttribute.E_STATE_NO_BUFFER_TIMEOUT,
                PlayerAttribute.E_NO_VIDEO,
                -> report?.invoke(CloudEvent.UNAVAILABLE)
                PlayerAttribute.EE_STATE_FORBID_4G_REMOTE_VIDEO -> report?.invoke(CloudEvent.DENIED)
            }
        }

        override fun onShowRateAndTime(
            attribute: PlayerAttribute<*>?,
            showTime: Boolean,
            rate: String?,
            time: Long,
        ) = Unit

        override fun onPlayStateClick(view: View?) = Unit
    }

    // Post even on the UI thread, so cleanup never races a synchronous SDK callback.
    private fun dispatch(action: () -> Unit) {
        ui.post {
            if (report != null && !callSdk(action)) report?.invoke(CloudEvent.ERROR)
        }
    }

    fun dispose() {
        report = null
        pending = null
        ui.removeCallbacksAndMessages(null)
        monitor?.let { player ->
            callSdk { player.stopPlay() }
            callSdk { player.destroyPlay() }
        }
        monitor = null
        container?.removeAllViews()
        container = null
        receiver?.let { id ->
            if (loginSent) callSdk { FunSDK.DevLogout(id, serial, 0) }
            callSdk { FunSDK.UnRegUser(id) }
        }
        receiver = null
    }

    private companion object {
        const val START_TIMEOUT_MS = 30_000L
        var initialized = false
    }
}

private fun callSdk(action: () -> Unit): Boolean =
    try {
        action()
        true
    } catch (_: Exception) {
        false
    } catch (_: LinkageError) {
        false
    }

private fun failure(code: Int): CloudEvent =
    when (code) {
        EFUN_ERROR.EE_DVR_NOPOWER,
        EFUN_ERROR.EE_DVR_PASSWORD_NOT_VALID,
        EFUN_ERROR.EE_DVR_PASSWORD_NOT_VALID2,
        EFUN_ERROR.EE_DVR_LOGIN_USER_NOEXIST,
        EFUN_ERROR.EE_DVR_USER_LOCKED,
        EFUN_ERROR.EE_DVR_USER_IN_BLACKLIST,
        EFUN_ERROR.EE_DVR_LOGIN_TOO_FREQUENTLY,
        EFUN_ERROR.EE_DVR_FORBID_4G_REMOTE_VIDEO,
        EFUN_ERROR.EE_IPC_FORBID_REMOTE_LOGIN,
        EFUN_ERROR.EE_PASSWORD_NOT_VALID,
        EFUN_ERROR.EE_CLOUD_DEV_USERNAME_INVALID,
        EFUN_ERROR.EE_CLOUD_DEV_PASSWORD_INVALID,
        -> CloudEvent.DENIED
        EFUN_ERROR.EE_TIMEOUT,
        EFUN_ERROR.EE_DVR_SDK_TIMEOUT,
        EFUN_ERROR.EE_NET,
        EFUN_ERROR.EE_MNETSDK_DEV_IS_OFFLINE,
        EFUN_ERROR.EE_DVR_XMSDK_OFFLINE,
        EFUN_ERROR.EE_DVR_XMSDK_CONNECT_IS_TIMEOUT,
        -> CloudEvent.UNAVAILABLE
        else -> CloudEvent.ERROR
    }
