package myicsee.app.camera

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myicsee.core.HostLoginRegistry
import myicsee.core.LensPair
import myicsee.core.LoginResult
import myicsee.core.selectUniqueProfile
import java.io.IOException

internal class CameraSetupRepository(
    context: Context,
) : CameraSetupPort {
    private val context = context.applicationContext
    private val vault = CameraVault(this.context)
    private val runner = CameraSessionRunner()
    private val gates = HostLoginRegistry(SystemClock::elapsedRealtime)

    override fun resume() = runner.resume()

    override fun pause() = runner.pause()

    private fun <T> withAttempt(
        host: String,
        block: () -> T,
    ): T {
        if (!gates.begin(host)) throw IOException("Retry cooldown or login capacity")
        var result = LoginResult.NETWORK_ERROR
        try {
            return block().also { result = LoginResult.SUCCESS }
        } finally {
            gates.finish(host, result)
        }
    }

    override suspend fun discover(): List<Candidate> =
        runner.execute { lease ->
            runner.useClient(lease, OnvifDiscovery()) { client ->
                client.search(context).map { Candidate(it.host, it.deviceService) }
            }
        }

    override suspend fun inspect(
        candidate: Candidate,
        user: String,
        password: String,
    ): List<StreamChoice> =
        runner.execute { lease ->
            withAttempt(candidate.host) {
                runner.useClient(lease, LegacyOnvifSetupMedia(context, candidate, user, password)) { client ->
                    client.profiles().map {
                        StreamChoice(
                            it.token,
                            it.name,
                            it.encoding,
                            it.width,
                            it.height,
                            it.sourceToken,
                        )
                    }
                }
            }
        }

    override suspend fun save(
        candidate: Candidate,
        name: String,
        user: String,
        password: String,
        selection: ProfileSelection,
    ): Boolean =
        runner.execute { lease ->
            withAttempt(candidate.host) {
                runner.useClient(lease, LegacyOnvifSetupMedia(context, candidate, user, password)) { client ->
                    val profiles = client.profiles()
                    val token = selection.token
                    val secondToken = selection.secondToken
                    val profile =
                        selectUniqueProfile(profiles, token) { it.token }
                            ?: throw IOException("Profile no longer available")
                    val uri = client.stream(profile)
                    var record =
                        CameraProfile
                            .of(CameraProfile.newId(), name, uri, user, password)
                            ?.withOnvif(candidate.service, profile.token)
                            ?: throw IOException("Invalid camera profile")
                    if (secondToken != null) {
                        val secondary =
                            selectUniqueProfile(profiles, secondToken) { it.token }
                                ?: throw IOException("Second profile no longer available")
                        if (!LensPair.eligible(
                                profile.token,
                                profile.sourceToken,
                                secondary.token,
                                secondary.sourceToken,
                            )
                        ) {
                            throw IOException("Distinct sources required")
                        }
                        record =
                            record.withSecondLens(
                                profile.sourceToken,
                                secondary.sourceToken,
                                client.stream(secondary),
                                secondary.token,
                            )
                                ?: throw IOException("Invalid second lens")
                    }
                    runner.commit(lease) { vault.save(record) }
                }
            }
        }

    override suspend fun saved(): List<SavedCamera> =
        withContext(Dispatchers.IO) {
            vault.ids().map { id ->
                val record = vault.read(id)
                SavedCamera(
                    id,
                    record?.name,
                    record?.host(),
                    record?.hasSecondLens() == true,
                    record?.hasOnvif() == true,
                )
            }
        }

    override suspend fun saveStream(
        address: String,
        name: String,
        user: String,
        password: String,
    ): Boolean =
        runner.execute { lease ->
            val record = ManualConnection.profile(address, name, user, password) ?: return@execute false
            runner.commit(lease) { vault.save(record) }
        }

    override suspend fun rename(
        id: String,
        name: String,
    ): Boolean =
        runner.execute { lease ->
            val updated = vault.read(id)?.renamed(name) ?: return@execute false
            runner.commit(lease) { vault.save(updated) }
        }

    override suspend fun delete(id: String): Boolean =
        runner.execute { lease -> runner.commit(lease) { vault.delete(id) } }
}
