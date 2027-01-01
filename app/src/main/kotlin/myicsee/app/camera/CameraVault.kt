package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val VAULT_ALIAS = "myicsee_camera_profiles_aes_v1"
private const val VAULT_KEY_BITS = 256
private const val VAULT_TAG_BITS = 128
private const val VAULT_NONCE_BYTES = 12
private const val VAULT_RECORD_LIMIT = 16384
private const val VAULT_MAX_CIPHER = 12288
private const val VAULT_MIN_CIPHER = 16

// Separate device-local encrypted camera records. Never included in portable backup.
// Callers require a confirmed disk write before reporting a profile or credential change as saved.
@SuppressLint("ApplySharedPref")
internal class CameraVault private constructor(
    context: Context,
    private val controls: Boolean,
) {
    constructor(context: Context) : this(context, false)

    private val context = context.applicationContext
    private val prefs =
        this.context.getSharedPreferences(
            if (controls) "camera_controls_v1" else "camera_profiles_v1",
            Context.MODE_PRIVATE,
        )

    private fun encode(profile: CameraProfile): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF(profile.name)
            out.writeUTF(profile.endpoint)
            out.writeUTF(profile.user)
            out.writeUTF(profile.password)
            out.writeUTF(profile.deviceService)
            out.writeUTF(profile.profileToken)
            if (profile.hasSecondLens()) {
                out.writeUTF(profile.firstSource)
                out.writeUTF(profile.secondSource)
                out.writeUTF(profile.secondEndpoint)
                out.writeUTF(profile.secondToken)
            }
        }
        return bytes.toByteArray()
    }

    @Synchronized
    fun save(p: CameraProfile?): Boolean {
        if (p == null || (!prefs.contains(p.id) && prefs.all.size >= CameraProfile.LIMIT)) return false
        var plain: ByteArray? = null
        return try {
            plain = encode(p)
            val record = encrypt(p.id, plain)
            prefs.edit().putString(p.id, record).commit()
        } catch (_: Exception) {
            false
        } finally {
            plain?.fill(0)
        }
    }

    private fun encrypt(
        id: String,
        plain: ByteArray,
    ): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(aad(controls, id))
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(cipher.iv) + "." + encoder.encodeToString(cipher.doFinal(plain))
    }

    private val links get() = context.getSharedPreferences("camera_p2p_v1", Context.MODE_PRIVATE)

    val cloud by lazy { CloudStore() }

    // Only the random Android Keystore record revisions. No password hashes or credential copies.
    fun controlRevision(id: String): String? {
        if (controls || !CameraProfile.idValid(id)) return null
        val video = prefs.getString(id, null)?.substringBefore('.') ?: return null
        val other = CameraVault(context, true).prefs.getString(id, null)?.substringBefore('.')
        if (video.length != 16 || (other != null && other.length != 16)) return null
        return video + "/" + (other ?: "-")
    }

    /** A damaged control record must never fall back to another login in the SDK. */
    fun verifiedControlLogin(camera: CameraProfile): CameraProfile? {
        val access = controlAccess(context, camera)
        return if (access.unreadable) null else access.profile
    }

    inner class CloudStore {
        fun find(camera: CameraProfile): CloudLink? {
            val encrypted = links.getString(camera.id, null)?.takeIf { it.length <= VAULT_RECORD_LIMIT } ?: return null
            val key = "link:${camera.id}:${camera.host()}"
            val bytes = runCatching { decrypt(key, encrypted) }.getOrNull() ?: return null
            return try {
                CloudLink.decode(bytes)
            } finally {
                bytes.fill(0)
            }
        }

        fun update(
            id: String,
            host: String?,
            link: CloudLink?,
        ): Boolean =
            synchronized(CameraVault::class.java) {
                val stored = read(id) ?: return@synchronized false
                if (stored.host() != host || controls) return@synchronized false
                if (link == null) return@synchronized links.edit().remove(id).commit()
                val plain = link.encode()
                try {
                    val sealed = encrypt("link:$id:$host", plain)
                    links.edit().putString(id, sealed).commit()
                } catch (_: Exception) {
                    false
                } finally {
                    plain.fill(0)
                }
            }
    }

    private fun decrypt(
        id: String,
        record: String,
    ): ByteArray? {
        val parts = record.split('.', limit = 3)
        require(parts.size == 2)
        val decoder = Base64.getDecoder()
        val nonce = decoder.decode(parts.first())
        val ciphertext = decoder.decode(parts.last())
        require(nonce.size == VAULT_NONCE_BYTES && ciphertext.size in VAULT_MIN_CIPHER..VAULT_MAX_CIPHER)
        val secret = key(false) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(VAULT_TAG_BITS, nonce))
        cipher.updateAAD(aad(controls, id))
        return cipher.doFinal(ciphertext)
    }

    // Earlier versions stored four fields, then six, with another four only for a second lens.
    private fun DataInputStream.decode(id: String): CameraProfile? {
        val profile = CameraProfile.of(id, readUTF(), readUTF(), readUTF(), readUTF()) ?: return null
        return if (available() == 0) profile else decodeOnvif(profile)
    }

    private fun DataInputStream.decodeOnvif(profile: CameraProfile): CameraProfile? {
        val device = readUTF()
        val token = readUTF()
        if (device.isEmpty() && token.isEmpty()) return profile.takeIf { available() == 0 }
        val primary = profile.withOnvif(device, token)
        return if (primary == null || available() == 0) {
            primary
        } else {
            primary.withSecondLens(readUTF(), readUTF(), readUTF(), readUTF())?.takeIf { read() == -1 }
        }
    }

    fun read(id: String?): CameraProfile? {
        if (id == null || !CameraProfile.idValid(id)) return null
        var plain: ByteArray? = null
        return try {
            val record = prefs.getString(id, null)?.takeIf { it.length <= VAULT_RECORD_LIMIT } ?: return null
            plain = decrypt(id, record)
            plain?.let { DataInputStream(it.inputStream()).use { input -> input.decode(id) } }
        } catch (_: Exception) {
            null
        } finally {
            plain?.fill(0)
        }
    }

    fun ids(): List<String> =
        prefs.all.keys
            .filter(CameraProfile::idValid)
            .sorted()
            .take(CameraProfile.LIMIT)

    fun delete(id: String): Boolean {
        if (!CameraProfile.idValid(id)) return false
        return synchronized(CameraEventStore) {
            if (!CameraEventStore.delete(context, id)) return@synchronized false
            removeCamera(id)
        }
    }

    private fun removeCamera(id: String): Boolean =
        synchronized(CameraZoneStore) {
            if (!CameraZoneStore.delete(context, id)) return@synchronized false
            val removed =
                synchronized(CameraVault::class.java) {
                    links.edit().remove(id).commit() && forgetControls(context, id) && prefs.edit().remove(id).commit()
                }
            if (removed) {
                CameraObservationService.stopIfCamera(context, id)
                CameraEventNotifications(context).silence(id, false)
                FrameRegionPicker.forget(context, id)
                CameraWidget.clear(context, id)
                XmEvidence.forget(id)
                StreamAlerts.restored(context, id, 0)
                StreamAlerts.restored(context, id, 1)
                val view = context.getSharedPreferences("viewer17", 0)
                view.edit().also { editor -> view.all.keys.filter { it.startsWith("$id.") }.forEach { editor.remove(it) } }.apply()
                HomeVpn.local(context, id)
                XmPtzControls.forget(context, id)
            }
            removed
        }

    companion object {
        @JvmStatic
        fun controlAccess(
            context: Context,
            camera: CameraProfile,
        ): ControlAccess = synchronized(CameraVault::class.java) {
            val controls = CameraVault(context, true)
            ControlAccess.stored(camera, controls.prefs.contains(camera.id), controls.read(camera.id))
        }

        /** Commands without a login form must wait for a reviewed, usable saved login. */
        fun reusableAccess(context: Context, camera: CameraProfile): ControlAccess {
            if (DvripLightingClient.needsReview(context, camera.host())) throw ControlReviewRequired()
            val access = controlAccess(context, camera)
            if (access.unreadable) throw ControlReviewRequired(unreadable = true)
            return access
        }

        @JvmStatic
        fun controlLogin(
            context: Context,
            camera: CameraProfile,
        ): CameraProfile = reusableAccess(context, camera).profile

        @JvmStatic
        fun rememberControls(
            context: Context,
            camera: CameraProfile,
            user: String,
            password: String,
            compatible: Boolean = false,
        ): Boolean =
            synchronized(CameraVault::class.java) {
                val stored = CameraVault(context).read(camera.id) ?: return@synchronized false
                if (stored.host() != camera.host() || !ControlFields.valid(user, password)) return@synchronized false
                val controls = CameraVault(context, true)
                if (!compatible && stored.user == user && stored.password == password) {
                    controls.prefs
                        .edit()
                        .remove(camera.id)
                        .commit()
                } else {
                    controls.save(ControlAccess.record(stored, user, password, compatible))
                }
            }

        @JvmStatic
        fun forgetControls(
            context: Context,
            id: String,
        ): Boolean =
            synchronized(CameraVault::class.java) {
                CameraProfile.idValid(id) &&
                    context.getSharedPreferences("viewer17", Context.MODE_PRIVATE).edit().remove("$id.localAccess26").commit() &&
                    CameraVault(context, true)
                        .prefs
                        .edit()
                        .remove(id)
                        .commit()
            }

        private fun aad(
            controls: Boolean,
            id: String,
        ): ByteArray {
            val domain = if (controls) "myicsee-control-v1:" else "myicsee-camera-v1:"
            return (domain + id).toByteArray(Charsets.US_ASCII)
        }

        private fun key(create: Boolean): SecretKey? =
            synchronized(CameraVault::class.java) {
                val store = KeyStore.getInstance("AndroidKeyStore")
                store.load(null)
                if (!store.containsAlias(VAULT_ALIAS)) {
                    if (!create) return@synchronized null
                    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                    val usage = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    generator.init(
                        KeyGenParameterSpec
                            .Builder(VAULT_ALIAS, usage)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(VAULT_KEY_BITS)
                            .build(),
                    )
                    generator.generateKey()
                }
                store.getKey(VAULT_ALIAS, null) as? SecretKey
            }
    }
}
