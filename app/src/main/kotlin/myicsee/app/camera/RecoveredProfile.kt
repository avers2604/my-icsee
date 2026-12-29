package myicsee.app.camera

import java.net.URI

/** Apply one verified stream to its saved camera. Network checks and persistence belong to the caller. */
internal object RecoveredProfile {
    fun merge(
        owner: CameraProfile,
        stream: CameraProfile,
        lens: Int,
    ): CameraProfile? {
        if (owner.id != stream.id || owner.host() != stream.host()) return null
        if (lens !in 0..1 || lens == 1 && !owner.hasSecondLens()) return null
        if (stream.deviceService != owner.deviceService || CameraStreamPolicy.playbackUri(stream) == null) return null
        if (stream.hasSecondLens() && !samePair(owner, stream, lens)) return null
        return if (owner.hasOnvif()) {
            mergeOnvif(owner, stream, lens)
        } else {
            ManualConnection.stream(stream.endpoint)?.let {
                CameraProfile.of(owner.id, owner.name, it, stream.user, stream.password)
            }
        }
    }

    private fun samePair(
        owner: CameraProfile,
        stream: CameraProfile,
        lens: Int,
    ) = lens == 0 &&
        owner.firstSource == stream.firstSource &&
        owner.secondSource == stream.secondSource &&
        owner.secondEndpoint == stream.secondEndpoint &&
        owner.secondToken == stream.secondToken

    private fun mergeOnvif(
        owner: CameraProfile,
        stream: CameraProfile,
        lens: Int,
    ): CameraProfile? {
        if (stream.profileToken.isBlank() || !allowsCredentials(owner, stream)) return null
        val primary = if (lens == 0) stream else owner
        val base =
            CameraProfile
                .of(owner.id, owner.name, primary.endpoint, stream.user, stream.password)
                ?.withOnvif(owner.deviceService, primary.profileToken)
        val other = if (lens == 1) stream else owner.secondLens()
        return when {
            !owner.hasSecondLens() -> base
            base == null || other == null || sameEndpoint(base, other) -> null
            else -> base.withSecondLens(owner.firstSource, owner.secondSource, other.endpoint, other.profileToken)
        }
    }

    // A login correction is separate from changing a stream. A pair shares one login.
    private fun allowsCredentials(
        owner: CameraProfile,
        stream: CameraProfile,
    ): Boolean {
        if (owner.user == stream.user && owner.password == stream.password) return true
        return !owner.hasSecondLens() && owner.endpoint == stream.endpoint && owner.profileToken == stream.profileToken
    }

    // The host is already pinned. An explicit default port does not make a distinct stream.
    private fun sameEndpoint(
        first: CameraProfile,
        second: CameraProfile,
    ): Boolean {
        val a = URI.create(first.endpoint)
        val b = URI.create(second.endpoint)
        return first.port() == second.port() && a.rawPath == b.rawPath && a.rawQuery == b.rawQuery
    }

    fun changed(
        owner: CameraProfile,
        stream: CameraProfile,
        lens: Int,
    ): Boolean {
        val result = merge(owner, stream, lens) ?: return false
        return if (lens == 1) {
            result.secondEndpoint != owner.secondEndpoint || result.secondToken != owner.secondToken
        } else {
            result.endpoint != owner.endpoint ||
                result.profileToken != owner.profileToken ||
                result.user != owner.user ||
                result.password != owner.password
        }
    }
}
