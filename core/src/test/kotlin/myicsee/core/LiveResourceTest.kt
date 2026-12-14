package myicsee.core

fun main() {
    val pool=LiveDecoderPool(2)
    val a=pool.acquire(1)!!
    check(pool.acquire(1)==null)
    val b=pool.acquire(2)!!
    check(pool.inUse()==2 && pool.acquire(3)==null)
    a.close();val c=pool.acquire(1)!!;a.close()
    check(pool.inUse()==2 && pool.acquire(1)==null)
    b.close();c.close();check(pool.inUse()==0)
    val single=LiveDecoderPool(1)
    single.acquire(1)!!.use { check(single.acquire(2)==null) }
    check(single.inUse()==0)
    val clock=LiveRenderClock()
    val now=1_000_000_000L
    check(clock.targetNs(0,now)==now+60_000_000L)
    check(clock.targetNs(40_000,now+30_000_000)==now+100_000_000L)
    check(clock.targetNs(39_000,now+31_000_000)==null)
    check(clock.targetNs(500_000,now+40_000_000)==null)
    check(clock.targetNs(80_000,now+500_000_000)==null)
    clock.reset()
    check(clock.targetNs(1_000_000,now+500_000_000)==now+560_000_000L)
    check(clock.targetNs(-1,now)==null)
    println("Live decoder lease and render policy checks passed")
}
