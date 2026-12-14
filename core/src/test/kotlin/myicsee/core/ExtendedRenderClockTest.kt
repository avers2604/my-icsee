package myicsee.core

fun main(){
    val clock=LiveRenderClock()
    val base=1_000_000_000L
    check(clock.targetNs(0,base)==base+60_000_000L)
    for(second in 1L..120L){
        val now=base+second*1_000_000_000L
        check(clock.targetNs(second*1_000_000L,now)==now+60_000_000L)
    }
    check(clock.targetNs(136_000_000L,base+136_000_000_000L)==null)
    println("Extended render clock checks passed")
}
