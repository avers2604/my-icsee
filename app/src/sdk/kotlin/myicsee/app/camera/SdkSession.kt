package myicsee.app.camera

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Message
import com.lib.EFUN_ATTR
import com.lib.EFUN_ERROR
import com.lib.EUIMSG
import com.lib.FunSDK
import com.lib.IFunSDKResult
import com.lib.MsgContent
import com.lib.SDKCONST
import com.manager.XMFunSDKManager
import myicsee.app.R

/** Single SDK instance per process. The LAN variant never initializes the cloud platform. */
internal object SdkRuntime {
    private enum class State { NEW, FAILED, READY }
    private var state = State.NEW
    private var owner: SdkSession? = null

    fun acquire(session: SdkSession): Boolean {
        if (owner != null) return false
        owner = session
        return true
    }

    fun release(session: SdkSession) {
        if (owner === session) owner = null
    }

    fun initialize(app: Application) {
        if (state == State.READY) return
        check(state == State.NEW)
        state = State.FAILED
        val directory = app.noBackupFilesDir.resolve("camera-sdk")
        check(directory.isDirectory || directory.mkdirs())
        if (CloudProvider.AVAILABLE) {
            @Suppress("DEPRECATION")
            val manager = XMFunSDKManager.getInstance().initXMCloudPlatform(app)
            check(manager.isLoadLibrarySuccess)
        } else {
            check(FunSDK.isLoadLibrarySuccess)
            FunSDK.SetApplication(app)
            check(FunSDK.Init(0, null) >= 0)
            FunSDK.DisableConnectExtranet()
            FunSDK.SetFunStrAttr(EFUN_ATTR.APP_PATH, directory.absolutePath + "/")
            FunSDK.MyInitNetSDK()
        }
        XMFunSDKManager.getInstance().setConnectDevTryAgainNum(0)
        check(FunSDK.SysInitLocal(directory.resolve("devices.db").absolutePath) >= 0)
        state = State.READY
    }
}

/** At most one explicit device login. A response after pause, denial or disconnect is terminal. */
internal class SdkGate {
    private enum class State { FRESH, CHECKING, SENT, OPEN, CLOSED }
    private var state = State.FRESH
    val sent get() = state == State.SENT || state == State.OPEN
    val open get() = state == State.OPEN
    val checking get() = state == State.CHECKING
    val closed get() = state == State.CLOSED

    fun checkDevice(): Boolean {
        if (state != State.FRESH) return false
        state = State.CHECKING
        return true
    }

    fun sendLogin(): Boolean {
        if (!checking) return false
        state = State.SENT
        return true
    }

    fun login(ok: Boolean): Boolean {
        if (state != State.SENT) return false
        state = if (ok) State.OPEN else State.CLOSED
        return ok
    }

    fun end() { state = State.CLOSED }
}

internal class SdkSession(
    private val app: Application,
    private val host: String,
    val device: String,
    private val remote: Boolean,
    private val valid: () -> Boolean,
    private val ready: (Int) -> Unit,
    private val result: (Message, MsgContent?) -> Unit,
    private val failed: (Int) -> Unit,
) : AutoCloseable, IFunSDKResult {
    private val main = Handler(Looper.getMainLooper())
    private var receiver: Int? = null
    private val gate = SdkGate()
    private var reserved = false
    private var released = false
    private var denied = false
    private var accepted = false
    private var attempted = false
    private var send: (() -> Unit)? = null
    private var remoteSlot: CloudLogin.Attempt? = null
    private val timeout = Runnable { fail(R.string.sdk24_timeout) }

    fun connect(user: String, password: String) {
        if (!gate.checkDevice()) return
        if (!valid()) return fail(R.string.sdk24_route)
        if (!SdkRuntime.acquire(this)) return fail(R.string.dvrip_session_active)
        if (remote) {
            remoteSlot = CloudLogin.shared.begin(device) ?: return fail(R.string.cloud_locked)
        }
        reserved = DvripLightingClient.beginSdk(app, host)
        if (!reserved) return fail(R.string.cloud_locked)
        safely {
            SdkRuntime.initialize(app)
            val id = FunSDK.RegUser(this)
            check(id >= 0)
            receiver = id
            send = {
                if (gate.sendLogin()) {
                    if (valid()) {
                        attempted = true
                        val code = FunSDK.DevLogin(id, device, user, password, 0)
                        if (code < 0) loginFailure(code)
                    } else fail(R.string.sdk24_route)
                }
            }
            main.postDelayed(timeout, 25_000)
            if (FunSDK.SysGetDevState(id, device, 0) < 0) fail(R.string.sdk24_unavailable)
        }
    }

    private fun loginFailure(code: Int) {
        denied = code !in setOf(
            EFUN_ERROR.EE_TIMEOUT, EFUN_ERROR.EE_DVR_SDK_TIMEOUT, EFUN_ERROR.EE_NET,
            EFUN_ERROR.EE_MNETSDK_DEV_IS_OFFLINE, EFUN_ERROR.EE_DVR_XMSDK_OFFLINE,
            EFUN_ERROR.EE_DVR_XMSDK_CONNECT_IS_TIMEOUT,
        )
        fail(if (denied) R.string.sdk24_denied else R.string.sdk24_unavailable)
    }

    private fun fail(reason: Int) {
        if (released) return
        // The binding stops media and motors first, then releases this login.
        failed(reason)
        close()
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (_: LinkageError) {
            fail(R.string.sdk24_init_error)
        } catch (_: Exception) {
            fail(R.string.sdk24_unavailable)
        }
    }

    override fun OnFunSDKResult(message: Message, details: MsgContent?): Int {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            receive(message, details)
        } else {
            // Callback objects are pooled. Retain only the fields needed by this session.
            val detached = Message.obtain().apply {
                what = message.what
                arg1 = message.arg1
                arg2 = message.arg2
            }
            val payload = details?.let { src ->
                MsgContent().apply {
                    str = src.str
                    arg3 = src.arg3
                    sender = src.sender
                    seq = src.seq
                    pData = src.pData?.copyOf()
                }
            }
            main.post { try { receive(detached, payload) } finally { detached.recycle() } }
        }
        return 0
    }

    private fun receive(msg: Message, data: MsgContent?) {
        if (released || gate.closed) return
        safely {
            if (!valid()) return fail(R.string.sdk24_route)
            when (msg.what) {
                EUIMSG.SYS_GET_DEV_STATE -> {
                    if (!gate.checking) return
                    val key = data?.str
                    if (!key.isNullOrEmpty() && !key.equals(device, true) &&
                        (remote || key != host)
                    ) return
                    if (msg.arg1 <= 0) {
                        if (msg.arg1 == SDKCONST.EFunDevState.NotAllowed) {
                            denied = true
                            fail(R.string.sdk24_denied)
                        } else fail(R.string.sdk24_unavailable)
                    } else {
                        val login = send
                        send = null
                        login?.invoke()
                    }
                }
                EUIMSG.DEV_LOGIN -> {
                    if (!gate.sent || gate.open) return
                    if (!gate.login(msg.arg1 == 0)) return loginFailure(msg.arg1)
                    main.removeCallbacks(timeout)
                    accepted = true
                    ready(checkNotNull(receiver))
                }
                EUIMSG.ON_DEV_DISCONNECT, EUIMSG.DEV_ON_DISCONNECT -> fail(R.string.sdk24_unavailable)
                else -> if (gate.open) result(msg, data)
            }
        }
    }

    override fun close() {
        if (released) return
        released = true
        gate.end()
        main.removeCallbacks(timeout)
        send = null
        receiver?.let { id ->
            if (attempted) runCatching { FunSDK.DevLogout(id, device, 0) }
            runCatching { FunSDK.UnRegUser(id) }
        }
        receiver = null
        if (reserved) DvripLightingClient.finishSdk(app, host, accepted, denied)
        remoteSlot?.end(denied)
        remoteSlot = null
        SdkRuntime.release(this)
    }
}
