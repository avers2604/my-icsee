package myicsee.app.camera

import android.content.Context

/** Kotlin setup port with the audited legacy SOAP client as the only production implementation.
 *  A future upstream adapter must pass transport and wire fixtures before replacing it.
 */
internal interface OnvifSetupMedia : AutoCloseable {
    fun profiles(): List<OnvifMediaCodec.Profile>

    fun stream(profile: OnvifMediaCodec.Profile): String
}

internal class LegacyOnvifSetupMedia(
    context: Context,
    candidate: Candidate,
    user: String,
    password: String,
) : OnvifSetupMedia {
    private val delegate =
        OnvifMediaClient(
            context,
            OnvifDiscovery.Result(candidate.host, candidate.service),
            user,
            password,
            candidate.networkHandle?.let { CameraLan.requireNetwork(context, it) },
        )

    override fun profiles() = delegate.profiles()

    override fun stream(profile: OnvifMediaCodec.Profile) = delegate.stream(profile)

    override fun close() = delegate.close()
}
