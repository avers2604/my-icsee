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

internal class CameraSetupRepository(context: Context) : CameraSetupPort {
    private val context = context.applicationContext
    private val vault = CameraVault(this.context)
    private val runner = CameraSessionRunner()
    private val lock = Any()
    private val gates = mutableMapOf<String, LoginGate>()

    override fun resume() = runner.resume()
    override fun pause() = runner.pause()

    private fun <T> withAttempt(host: String, block: () -> T): T {
        val gate = synchronized(lock) {
            gates.getOrPut(host) { LoginGate(SystemClock::elapsedRealtime) }
        }
        if (!gate.begin()) throw IOException("Retry cooldown")
        var result = LoginResult.NETWORK_ERROR
        try {
            return block().also { result = LoginResult.SUCCESS }
        } finally { gate.finish(result) }
    }

    override suspend fun discover(): List<Candidate> = runner.execute { lease ->
        runner.useClient(lease, OnvifDiscovery()) { client ->
            client.search(context).map { Candidate(it.host, it.deviceService) }
        }
    }

    private fun media(candidate: Candidate, user: String, password: String) =
        OnvifMediaClient(context, OnvifDiscovery.Result(candidate.host, candidate.service), user, password)

    override suspend fun inspect(candidate: Candidate, user: String, password: String): List<StreamChoice> =
        runner.execute { lease ->
            withAttempt(candidate.host) {
                runner.useClient(lease, media(candidate, user, password)) { client ->
                    client.profiles().map { StreamChoice(it.token, it.name, it.encoding, it.width, it.height, it.sourceToken) }
                }
            }
        }

    override suspend fun save(candidate: Candidate, name: String, user: String, password: String, token: String, secondToken: String?): Boolean =
        runner.execute { lease ->
            withAttempt(candidate.host) {
                runner.useClient(lease, media(candidate, user, password)) { client ->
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
                    runner.commit(lease) { vault.save(record) }
                }
            }
        }

    override suspend fun saved(): List<SavedCamera> = withContext(Dispatchers.IO) {
        vault.ids().map { id ->
            val record = vault.read(id)
            SavedCamera(id, record?.name, record?.host(), record?.hasSecondLens() == true)
        }
    }

    override suspend fun delete(id: String): Boolean = runner.execute { lease -> runner.commit(lease) { vault.delete(id) } }
}
