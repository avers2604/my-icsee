package myicsee.core

private fun sr(source:Long,seconds:Long,rtp:Long):ByteArray {
    val a=ByteArray(28);a[0]=0x80.toByte();a[1]=200.toByte();a[3]=6
    fun put(i:Int,v:Long){repeat(4){a[i+it]=(v ushr (24-it*8)).toByte()}}
    put(4,source);put(8,seconds);put(16,rtp);return a
}
fun main(){
    val observer=RtcpAvObserver()
    check(!observer.report(1,sr(7,100,90000),0))
    check(observer.sample(0,7,99000,100))
    check(observer.sample(2,9,8800,100))
    check(observer.offsetUs(100)==null)
    check(!observer.report(1,sr(8,100,90000),100))
    check(observer.report(1,sr(7,100,90000),100))
    check(observer.report(3,sr(9,100,8000),100))
    check(observer.offsetUs(100)==0L)
    check(!observer.sample(2,8,9600,101))
    check(observer.sample(2,9,9600,200))
    check(observer.offsetUs(200)==100000L)
    check(observer.offsetUs(6000)==null)
    check(observer.offsetUs(99)==null)
    observer.reset()
    check(observer.offsetUs(200)==null)
    println("RTCP source-bound observation checks passed")
}
