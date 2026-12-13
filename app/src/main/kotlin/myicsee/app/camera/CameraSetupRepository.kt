package myicsee.app.camera

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myicsee.core.LoginGate
import myicsee.core.LoginResult
import myicsee.core.selectUniqueProfile
import myicsee.core.LensPair

internal data class Candidate(val host: String, val service: String)
internal data class StreamChoice(val token: String, val label: String, val codec: String, val width: Int, val height: Int, val source: String)
internal data class SavedCamera(val id: String, val name: String?, val host: String?, val dualLens: Boolean)

internal class CameraSetupRepository(context: Context) {
    private val context = context.applicationContext
    private val vault = CameraVault(this.context)
    private val lock = Any()
    private var foreground = false
    private var active: AutoCloseable? = null
    private val gates = mutableMapOf<String, LoginGate>()

    fun resume() = synchronized(lock) { foreground = true }
    fun pause() {
        val resource = synchronized(lock) {
            foreground = false
            active.also { active = null }
        }
        runCatching { resource?.close() }
    }

    private fun <T : AutoCloseable, R> useClient(client: T, block: (T) -> R): R {
        try {
            synchronized(lock) {
                check(foreground && active == null) { "Operation unavailable" }
                active = client
            }
            return block(client)
        } finally {
            try { client.close() } finally {
                synchronized(lock) { if (active === client) active = null }
            }
        }
    }

    private fun <T> withAttempt(host: String, block: () -> T): T {
        val gate = synchronized(lock) {
            check(foreground)
            gates.getOrPut(host) { LoginGate(SystemClock::elapsedRealtime) }
        }
        if (!gate.begin()) throw IOException("Retry cooldown")
        var result = LoginResult.NETWORK_ERROR
        try {
            return block().also { result = LoginResult.SUCCESS }
        } finally { gate.finish(result) }
    }

    suspend fun discover(): List<Candidate> = withContext(Dispatchers.IO) {
        useClient(OnvifDiscovery()) { client ->
            client.search(context).map { Candidate(it.host, it.deviceService) }
        }
    }

    private fun media(candidate: Candidate, user: String, password: String) =
        OnvifMediaClient(context, OnvifDiscovery.Result(candidate.host, candidate.service), user, password)

    suspend fun inspect(candidate: Candidate, user: String, password: String): List<StreamChoice> =
        withContext(Dispatchers.IO) {
            withAttempt(candidate.host) {
                useClient(media(candidate, user, password)) { client ->
                    client.profiles().map { StreamChoice(it.token, it.name, it.encoding, it.width, it.height, it.sourceToken) }
                }
            }
        }

    suspend fun save(candidate: Candidate, name: String, user: String, password: String, token: String, secondToken: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            withAttempt(candidate.host) {
                useClient(media(candidate, user, password)) { client ->
                    val profiles = client.profiles()
                    val profile = selectUniqueProfile(profiles, token) { it.token }
                        ?: throw IOException("Profile no longer available")
                    val uri = client.stream(profile)
                    var record = CameraProfile.of(CameraProfile.newId(), name, uri, user, password)
                        ?.withOnvif(candidate.service, profile.token)
                        ?: throw IOException("Invalid camera profile")
                    if (secondToken != null) {
                        val secondary = selectUniqueProfile(profiles, secondToken) { it.token }
                            ?: throw IOException("Second profile no longer available")
                        if (!LensPair.eligible(profile.token, profile.sourceToken, secondary.token, secondary.sourceToken))
                            throw IOException("Distinct sources required")
                        record = record.withSecondLens(profile.sourceToken, secondary.sourceToken, client.stream(secondary), secondary.token)
                            ?: throw IOException("Invalid second lens")
                    }
                    synchronized(lock) {
                        check(foreground && active === client)
                        vault.save(record)
                    }
                }
            }
        }

    suspend fun saved(): List<SavedCamera> = withContext(Dispatchers.IO) {
        vault.ids().map { id ->
            val record = vault.read(id)
            SavedCamera(id, record?.name, record?.host(), record?.hasSecondLens() == true)
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) { vault.delete(id) }
}
