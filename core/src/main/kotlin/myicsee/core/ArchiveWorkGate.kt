package myicsee.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

private const val MAX_INSPECTED = 1024
private const val MAX_REMOVALS = 64

/** An archive worker owns its lease until its socket, codec and staging work finish. */
class ArchiveWorkGate(
    private val admission: PlaybackAdmission = PlaybackAdmission(),
) {
    class Lease internal constructor(
        private val lease: PlaybackAdmission.Lease,
    ) : AutoCloseable {
        override fun close() {
            lease.close()
        }
    }

    fun tryAcquire(): Lease? = admission.tryAcquire(PlaybackKind.ARCHIVE)?.let(::Lease)

    companion object {
        val shared = ArchiveWorkGate(PlaybackAdmission.shared)
    }
}

/** Best-effort cleanup of only the private cache filenames created by archive export. */
object ArchiveStaging {
    const val MIN_AGE_MS = 24L * 60 * 60 * 1000
    private val owned = Regex("myicsee_(export|thumb)_-?[0-9]{1,20}\\.mp4")

    fun prune(
        cache: File,
        now: Long,
    ): Int {
        if (now < MIN_AGE_MS) return 0
        var removed = 0
        runCatching {
            Files.newDirectoryStream(cache.toPath()).use { entries ->
                for (path in entries
                    .asSequence()
                    .take(
                        MAX_INSPECTED,
                    ).filter { owned.matches(it.fileName.toString()) }) {
                    if (removed >= MAX_REMOVALS) break
                    runCatching {
                        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                            val stamp = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()
                            if (stamp >= 0 && stamp <= now - MIN_AGE_MS && Files.deleteIfExists(path)) removed++
                        }
                    }
                }
            }
        }
        return removed
    }
}
