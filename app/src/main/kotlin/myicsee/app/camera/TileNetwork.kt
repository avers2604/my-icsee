package myicsee.app.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import myicsee.app.R

internal enum class TileNetwork(@StringRes val title: Int) {
    WIFI(R.string.route22_wifi),
    LOCAL(R.string.route22_local),
    VPN(R.string.route22_vpn),
}

internal fun CameraLan.connectionLabel(context: Context): TileNetwork {
    if (remote) return TileNetwork.VPN
    val wifi = runCatching {
        context.getSystemService(ConnectivityManager::class.java)?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrNull()
    return if (wifi == true) TileNetwork.WIFI else TileNetwork.LOCAL
}

@Composable
internal fun CameraWallTile.streamLabel(@StringRes fallback: Int): String {
    val label = connection ?: return stringResource(fallback)
    if (adapted) return stringResource(
        if (hot) R.string.stream28_heat_lite else R.string.stream28_auto_lite,
        stringResource(label.title),
    )
    if (hot) return stringResource(R.string.stream28_heat_status, stringResource(label.title))
    return stringResource(
        if (lightweight) R.string.route22_economy else R.string.route22_active,
        stringResource(label.title),
    )
}

/** A handoff is possible only after receiving video. Reset only after stable playback or explicit stop. */
internal class TileHandoff {
    private var used = false

    fun routeError(@StringRes message: Int) =
        message == R.string.camera_preview_network || message == R.string.home_vpn_lost

    fun take(rendered: Boolean, automatic: Boolean, resumed: Boolean, approved: Boolean): Boolean {
        if (used || !rendered || !automatic || !resumed || !approved) return false
        used = true
        return true
    }

    fun reset() {
        used = false
    }
}
