package myicsee.app.camera

import android.content.Context
import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.OnvifMediaCodec.Profile
import java.io.IOException
import java.net.URI

private const val PROFILE_BUDGET_MS = 2_500L

/** Read-only selection. Never infer lens identity from resolution, profile order or a vendor path. */
internal fun smallerProfile(
    options: List<Profile>,
    token: String,
    source: String,
): Profile? {
    val safe = availableProfiles(options, token, source)
    val main = safe.single { it.token == token }
    if (main.pixels() == Long.MAX_VALUE) return null
    return safe
        .filter { it.pixels() < main.pixels() }
        .minWithOrNull(compareBy(Profile::pixels, { it.encoding != "H264" }))
}

internal fun tileProfile(
    owner: CameraProfile,
    lens: Int,
    token: String,
    url: String,
): CameraProfile? {
    val anchor = if (lens == 0) owner else owner.secondLens() ?: return null
    if (token == anchor.profileToken) return null
    val trial =
        CameraProfile
            .of(anchor.id, anchor.name, url, anchor.user, anchor.password)
            ?.withOnvif(anchor.deviceService, token) ?: return null
    if (trial.host() != anchor.host() || trial.port() != anchor.port()) return null
    val original = URI.create(anchor.endpoint)
    val alternate = URI.create(trial.endpoint)
    if (original.rawPath == alternate.rawPath && original.rawQuery == alternate.rawQuery) return null
    return trial.takeIf { RecoveredProfile.merge(owner, trial, lens) != null }
}

/** Owned by one tile and one network watch. Only the opt-in flag survives the tile. */
internal class TileProfileRequest : AutoCloseable {
    @Volatile private var client: OnvifMediaClient? = null
    @Volatile private var closed = false

    suspend fun find(
        context: Context,
        owner: CameraProfile,
        lens: Int,
        network: Network,
    ): CameraProfile? =
        coroutineScope {
            // A sleeping ONVIF service must not hold up the saved RTSP profile for several timeouts.
            val expiry = launch {
                delay(PROFILE_BUDGET_MS)
                close()
            }
            try {
                resolve(context, owner, lens, network)
            } finally {
                expiry.cancel()
            }
        }

    private suspend fun resolve(
        context: Context,
        owner: CameraProfile,
        lens: Int,
        network: Network,
    ): CameraProfile? =
        withContext(Dispatchers.IO) {
            val anchor = if (lens == 0) owner else owner.secondLens() ?: return@withContext null
            val source = if (lens == 0) owner.firstSource else owner.secondSource
            val result = OnvifDiscovery.Result(anchor.host(), anchor.deviceService)
            try {
                val media =
                    OnvifMediaClient(context, result, anchor.user, anchor.password, network, cameraId = owner.id)
                client = media
                media.use {
                    ensureActive()
                    if (closed) return@use null
                    val choice = smallerProfile(it.profiles(), anchor.profileToken, source) ?: return@use null
                    ensureActive()
                    if (closed) return@use null
                    val url = it.stream(choice)
                    ensureActive()
                    if (closed) return@use null
                    tileProfile(owner, lens, choice.token, url)
                }
            } catch (denied: CameraAccessDenied) {
                // Refusal must not trigger another login through the original or a different profile.
                throw denied
            } catch (_: IOException) {
                null
            } finally {
                client = null
            }
        }

    override fun close() {
        closed = true
        client?.close()
        client = null
    }
}
