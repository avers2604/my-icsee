package myicsee.core

private fun n(t:Int,v:Int=1)=byteArrayOf((t*2).toByte(),1,v.toByte())
fun main(){
    val g=HevcRecoveryGate()
    fun a(vararg nals:ByteArray,loss:Boolean=false)=HevcAccessUnit(1L,nals.toList(),loss)
    check(g.accept(a(n(1)))==null)
    check(g.accept(a(n(32),n(33),n(34)))==null)
    check(g.accept(a(n(1)))==null)
    val first=g.accept(a(n(19)))!!
    check(first.reconfigure && first.key && first.configuration.size==21)
    check(!g.accept(a(n(1)))!!.reconfigure)
    check(g.accept(a(n(1),loss=true))==null)
    check(g.accept(a(n(19)))==null)
    check(g.accept(a(n(32),n(33),n(34),n(20)))!!.reconfigure)
    check(g.accept(a(n(33,2),n(1)))==null)
    check(g.accept(a(n(19)))!!.reconfigure)
    val independent=HevcRecoveryGate()
    check(independent.accept(a(n(19)))==null)
    println("HEVC recovery fixtures passed")
}
