package myicsee.core

/** Explicit fragment navigation and bounded, on-demand archive thumbnails. */
object ArchiveBrowse {
    const val THUMBNAIL_SECONDS=5
    const val THUMBNAIL_BYTES=8*1024*1024
    const val THUMBNAIL_COUNT=8
    const val THUMBNAIL_ALLOCATION_BYTES=512*1024
    @JvmStatic fun shift(offset:Int,delta:Int,seconds:Int):Int {
        require(seconds in 1..86400 && offset in 0 until seconds && delta in setOf(-30,30))
        return (offset+delta).coerceIn(0,seconds-1)
    }
}
