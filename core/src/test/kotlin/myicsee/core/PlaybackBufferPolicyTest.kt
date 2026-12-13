package myicsee.core

fun main(){
    val mib=1024*1024
    check(PlaybackBufferPolicy.targetBytes(1,false)==16*mib)
    check(PlaybackBufferPolicy.targetBytes(2,false)==8*mib)
    check(PlaybackBufferPolicy.targetBytes(1,true)==4*mib)
    check(PlaybackBufferPolicy.targetBytes(2,false)*2==PlaybackBufferPolicy.targetBytes(1,false))
    for((streams,card) in listOf(0 to false,3 to false,2 to true,0 to true,-1 to false)){
        check(runCatching{PlaybackBufferPolicy.targetBytes(streams,card)}.exceptionOrNull() is IllegalArgumentException)
    }
    println("PlaybackBufferPolicy: 9 checks passed")
}
