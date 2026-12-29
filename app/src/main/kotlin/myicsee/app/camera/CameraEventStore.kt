package myicsee.app.camera

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ENCODED_LIMIT = 24000
private const val KEY_BITS = 256
private const val MAX_CIPHERTEXT = 16400
private const val NONCE_BYTES = 12
private const val TAG_BITS = 128
private const val TAG_BYTES = 16

/** Encrypted event metadata, scoped to a saved camera UUID. No images, addresses or credentials. */
internal object CameraEventStore {
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    private const val ALIAS = "myicsee_events_aes_v1"
    private const val PREFS = "camera_events_v1"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            if (!create) return null
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec
                    .Builder(
                        ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    ).setBlockModes(
                        KeyProperties.BLOCK_MODE_GCM,
                    ).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    .build(),
            )
            generator.generateKey()
        }
        return ks.getKey(ALIAS, null) as? SecretKey
    }

    private fun aad(id: String) = ("myicsee-events-v1:" + id).toByteArray(Charsets.US_ASCII)

    private fun read(
        context: Context,
        id: String,
        now: Long,
    ): List<AlarmEvent> {
        require(CameraProfile.idValid(id))
        val raw = prefs(context).getString(id, null) ?: return emptyList()
        require(raw.length <= ENCODED_LIMIT)
        val parts = raw.split('.')
        require(parts.size == 2)
        val iv = Base64.getDecoder().decode(parts[0])
        val body = Base64.getDecoder().decode(parts[1])
        require(iv.size == NONCE_BYTES && body.size in TAG_BYTES..MAX_CIPHERTEXT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key(false)), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(id))
        val plain = cipher.doFinal(body)
        return try {
            AlarmHistory.decode(plain.toString(Charsets.UTF_8), now)
        } finally {
            plain.fill(0)
        }
    }

    private fun write(
        context: Context,
        id: String,
        events: List<AlarmEvent>,
        now: Long,
    ) {
        require(CameraProfile.idValid(id))
        val p = prefs(context)
        if (events.isEmpty()) {
            check(p.edit().remove(id).commit())
            return
        }
        require(p.contains(id) || p.all.size < CameraProfile.LIMIT)
        val plain = AlarmHistory.encode(events, now).toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(true)))
            cipher.updateAAD(aad(id))
            val raw =
                Base64.getEncoder().encodeToString(cipher.iv) + "." +
                    Base64.getEncoder().encodeToString(cipher.doFinal(plain))
            check(p.edit().putString(id, raw).commit())
        } finally {
            plain.fill(0)
        }
    }

    @Synchronized fun load(
        context: Context,
        id: String,
        persistRetention: Boolean = true,
    ): List<AlarmEvent>? =
        runCatching {
            val now = System.currentTimeMillis()
            val events = read(context, id, now)
            // Retention is enforced whenever the camera history is opened.
            if (persistRetention && prefs(context).contains(id)) write(context, id, events, now)
            events
        }.getOrNull()

    @Synchronized fun markReviewed(
        context: Context,
        id: String,
        event: AlarmEvent,
        reviewed: Boolean,
    ): Boolean =
        runCatching {
            val now = System.currentTimeMillis()
            val old = read(context, id, now)
            val updated = AlarmHistory.mark(old, event, reviewed)
            if (updated == old) return old.contains(event.copy(reviewed = reviewed))
            write(context, id, updated, now)
            changes.value++
            true
        }.getOrDefault(false)

    @Synchronized fun append(
        context: Context,
        id: String,
        event: AlarmEvent,
    ): List<AlarmEvent>? =
        runCatching {
            // A camera deleted while observation was closing must not recreate its history.
            require(CameraVault(context).read(id) != null)
            val now = System.currentTimeMillis()
            val events = AlarmHistory.retain(listOf(event) + read(context, id, now), now)
            write(context, id, events, now)
            changes.value++
            events
        }.getOrNull()

    @JvmStatic @Synchronized
    fun delete(
        context: Context,
        id: String,
    ): Boolean =
        CameraProfile.idValid(id) && runCatching {
            val deleted = prefs(context).edit().remove(id).commit()
            if (deleted) changes.value++
            deleted
        }.getOrDefault(false)
}
