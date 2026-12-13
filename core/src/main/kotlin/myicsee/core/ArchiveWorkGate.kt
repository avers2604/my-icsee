package myicsee.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.atomic.AtomicReference

/** An archive worker owns its lease until its socket, codec and staging work finish. */
class ArchiveWorkGate {
    private val active=AtomicReference<Lease?>(null)
    class Lease internal constructor(private val gate:ArchiveWorkGate):AutoCloseable {
        override fun close(){gate.active.compareAndSet(this,null)}
    }
    fun tryAcquire():Lease? {
        val next=Lease(this)
        return if(active.compareAndSet(null,next))next else null
    }
    companion object { val shared=ArchiveWorkGate() }
}

/** Best-effort cleanup of only the private cache filenames created by archive export. */
object ArchiveStaging {
    const val MIN_AGE_MS=24L*60*60*1000
    private val owned=Regex("myicsee_(export|thumb)_-?[0-9]{1,20}\\.mp4")
    fun prune(cache:File,now:Long):Int {
        if(now<MIN_AGE_MS)return 0
        var removed=0
        runCatching {
            Files.newDirectoryStream(cache.toPath()).use{entries->
                for(path in entries.asSequence().take(1024)){
                    if(removed>=64)break
                    if(!owned.matches(path.fileName.toString()))continue
                    runCatching {
                        if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){
                            val stamp=Files.getLastModifiedTime(path,LinkOption.NOFOLLOW_LINKS).toMillis()
                            if(stamp>=0&&stamp<=now-MIN_AGE_MS&&Files.deleteIfExists(path))removed++
                        }
                    }
                }
            }
        }
        return removed
    }
}
