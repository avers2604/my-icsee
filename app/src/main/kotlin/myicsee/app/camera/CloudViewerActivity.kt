package myicsee.app.camera

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import myicsee.app.R

/** Live video only, no automatic re-login, playback in background or device control. */
internal class CloudViewerActivity : ComponentActivity() {
    private lateinit var screen: FrameLayout
    private lateinit var status: TextView
    private var playback: CloudPlayback? = null
    private var attempt: CloudLogin.Attempt? = null
    private val timeout = Runnable { end(CloudEvent.ERROR) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
            }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        screen = FrameLayout(this)
        status =
            TextView(this).apply {
                gravity = Gravity.CENTER
                setText(R.string.cloud_connecting)
            }
        root.addView(status)
        root.addView(screen, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(
            Button(this).apply {
                setText(R.string.cloud_close)
                setOnClickListener { finish() }
            },
        )
        setContentView(root)
        if (savedInstanceState != null) {
            finish()
        } else {
            screen.post { if (!isFinishing && !isDestroyed) startStream() }
        }
    }

    private fun startStream() {
        val target = CloudRouter.target(this, intent.getStringExtra(CloudRouter.ID))
        if (target == null) {
            end(CloudEvent.UNAVAILABLE)
            return
        }
        attempt = CloudLogin.shared.begin(target.serial)
        if (attempt == null) {
            status.setText(R.string.cloud_locked)
            return
        }
        try {
            val engine = checkNotNull(CloudProvider.create())
            playback = engine
            screen.postDelayed(timeout, TIMEOUT_MS)
            engine.start(this, screen, target) { event ->
                screen.post { if (playback === engine) received(event) }
            }
        } catch (_: Exception) {
            end(CloudEvent.ERROR)
        } catch (_: LinkageError) {
            end(CloudEvent.UNAVAILABLE)
        }
    }

    private fun received(event: CloudEvent) {
        when (event) {
            CloudEvent.CONNECTING -> status.setText(R.string.cloud_connecting)
            CloudEvent.PLAYING -> {
                screen.removeCallbacks(timeout)
                status.setText(R.string.cloud_playing)
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            else -> end(event)
        }
    }

    private fun end(event: CloudEvent) {
        stopStream(event == CloudEvent.DENIED)
        status.setText(
            when (event) {
                CloudEvent.DENIED -> R.string.cloud_denied
                CloudEvent.UNAVAILABLE -> R.string.cloud_unavailable
                else -> R.string.cloud_error
            },
        )
    }

    private fun stopStream(denied: Boolean = false) {
        attempt?.end(denied)
        attempt = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen.removeCallbacks(timeout)
        val previous = playback
        playback = null
        runCatching { previous?.close() }
        screen.removeAllViews()
    }

    override fun onPause() {
        stopStream()
        finish()
        super.onPause()
    }

    override fun onDestroy() {
        stopStream()
        super.onDestroy()
    }

    companion object {
        private const val TIMEOUT_MS = 30000L
    }
}
