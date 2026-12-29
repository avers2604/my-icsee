package myicsee.app.camera

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import myicsee.app.MyICSeeTheme

/** No stream requests until the user presses Play. Returning to the wall never retries a failed login. */
internal class CameraWallActivity : ComponentActivity() {
    companion object {
        const val FIRST_PAIR = "selected_camera_ids"
        const val FIRST_LENSES = "selected_camera_lenses"
    }

    private var tiles by mutableStateOf<List<CameraWallTile>?>(null)
    private var choices: List<WallSource> = emptyList()
    private var resumed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        val style = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        setContent {
            MyICSeeTheme(dark = true) {
                CameraWallScreen(tiles, choices, resumed, { finish() }, ::expand)
            }
        }
        lifecycleScope.launch {
            choices = wallChoices(CameraSetupRepository(this@CameraWallActivity).saved())
            val group = WallAdmission()
            tiles =
                selectedWallPair(choices, intent.getStringArrayExtra(FIRST_PAIR), intent.getIntArrayExtra(FIRST_LENSES))
                    .mapIndexed { index, source ->
                        CameraWallTile(this@CameraWallActivity, index, source, group)
                    }
        }
    }

    private fun expand(source: WallSource) {
        if (!resumed || isFinishing) return
        stopAll()
        startActivity(
            Intent(this, CameraPreviewActivity::class.java)
                .putExtra(CameraPreviewActivity.EXTRA_ID, source.camera.id)
                .putExtra(CameraPreviewActivity.EXTRA_LENS, source.lens),
        )
    }

    private fun stopAll() = tiles.orEmpty().forEach { it.stop() }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        stopAll()
        super.onPause()
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }
}
