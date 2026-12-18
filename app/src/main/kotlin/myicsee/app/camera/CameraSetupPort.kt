package myicsee.app.camera

internal data class Candidate(
    val host: String,
    val service: String,
)

internal data class StreamChoice(
    val token: String,
    val label: String,
    val codec: String,
    val width: Int,
    val height: Int,
    val source: String,
)

internal class ProfileSelection(
    val token: String,
    val secondToken: String? = null,
)

internal data class SavedCamera(
    val id: String,
    val name: String?,
    val host: String?,
    val dualLens: Boolean,
    val onvif: Boolean = false,
)

/** Session lifecycle only. Implementations retain their own resource and network policy. */
internal interface CameraSessionLifecycle {
    fun resume()

    fun pause()
}

/** Application-level setup boundary. No Android views, sockets or persisted credentials in results. */
internal interface CameraSetupPort : CameraSessionLifecycle {
    suspend fun discover(): List<Candidate>

    suspend fun inspect(
        candidate: Candidate,
        user: String,
        password: String,
    ): List<StreamChoice>

    suspend fun save(
        candidate: Candidate,
        name: String,
        user: String,
        password: String,
        selection: ProfileSelection,
    ): Boolean

    suspend fun saved(): List<SavedCamera>

    suspend fun saveStream(
        address: String,
        name: String,
        user: String,
        password: String,
    ): Boolean

    suspend fun rename(
        id: String,
        name: String,
    ): Boolean

    suspend fun delete(id: String): Boolean
}
