package myicsee.core

/** Target for Media3 sample queues only; not a hard process or decoder memory cap. */
object PlaybackBufferPolicy {
    @JvmStatic fun targetBytes(streams:Int,card:Boolean):Int {
        require(streams in 1..2 && (!card || streams==1))
        val mib=if(card)4 else 16/streams
        return mib*1024*1024
    }
}
