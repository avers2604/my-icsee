package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.provider.Settings

/** Permission to reuse the current saved login for one explicit user action on a direct route. */
internal object SdkAccess {
    private fun store(context: Context) = context.getSharedPreferences("viewer17", Context.MODE_PRIVATE)
    private fun key(id: String) = "$id.localAccess26"

    fun token(revision: String?, recent: SdkRecent) = revision?.let { it + ":" + recent.encode() }

    fun matches(saved: String?, revision: String?, recent: SdkRecent) =
        saved != null && saved == token(revision, recent)

    // Android network identifiers can be recycled after reboot. Never use an IP prefix as identity.
    fun scoped(revision: String?, boot: Int, handle: Long?): String? =
        if (revision == null || boot < 0 || handle == null || handle == 0L) null else "$revision/$boot/$handle"

    fun scope(context: Context, revision: String?, network: Network?): String? = runCatching {
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        scoped(revision, boot, network?.networkHandle)
    }.getOrNull()

    fun allowed(context: Context, id: String, recent: SdkRecent, network: Network?): Boolean = runCatching {
        val revision = scope(context, CameraVault(context).controlRevision(id), network)
        matches(store(context).getString(key(id), null), revision, recent)
    }.getOrDefault(false)

    fun clear(context: Context, id: String) {
        SdkLensLinks.clear(context, id)
        store(context).edit().remove(key(id)).apply()
    }

    fun verified(context: Context, id: String, recent: SdkRecent, revision: String?, network: Network?) {
        val token = token(scope(context, revision, network), recent)
        if (token != null && revision == CameraVault(context).controlRevision(id)) {
            store(context).edit().putString(key(id), token).apply()
        } else {
            clear(context, id)
        }
    }

    fun route(command: CameraCommand, lens: Int, dual: Boolean, direct: Boolean, allowed: Boolean): Boolean {
        if (lens != 0 || !direct) return false
        if (command == CameraCommand.CONFIGURE || command == CameraCommand.CONNECTION) return true
        // ONVIF sources do not identify XM channels. Never target a motor or lamp by lens index.
        return allowed && !dual && command != CameraCommand.VIDEO && command != CameraCommand.EVENTS
    }
}
