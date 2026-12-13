package myicsee.core
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
fun main(){
    val journal=AlarmJournal(3)
    check(journal.record(0,"HumanDetect","Start",0,1000)?.kind==AlarmKind.HUMAN)
    check(journal.record(0,"HumanDetect","Start",1,1001)==null)
    check(journal.record(0,"HumanDetect","Stop",2,1002)!=null)
    check(journal.record(0,"HumanDetect","Start",3,1003)!=null)
    check(journal.record(1,"HumanDetect","Start",4,1004)!=null)
    check(journal.snapshot().size==3)
    check(journal.snapshot().first().channel==1)
    check(journal.record(null,null,"Start",5,1005)?.kind==AlarmKind.OTHER)
    check(journal.record(64,"HumanDetect","Start",6,1006)==null)
    check(journal.record(0,"HumanDetect","Invalid",7,1007)==null)
    check(journal.record(0,"bad\nname","Start",8,1008)==null)
    check(journal.record(1,"HumanDetect","Start",35000,36000)!=null)
    check(!AlarmPolicy.HUMAN_ONLY.allows(AlarmKind.OTHER))
    check(AlarmPolicy.HUMAN_ONLY.allows(AlarmKind.HUMAN))
    check(AlarmPolicy.ALL.allows(AlarmKind.OTHER))
    check(!AlarmPolicy.OFF.allows(AlarmKind.HUMAN))
    fun frame(id:Int,sid:Int=7,size:Int=2)=ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).put(255.toByte()).put(1).putShort(0).putInt(sid).putInt(1).putShort(0).putShort(id.toShort()).putInt(size).put(byteArrayOf(123,125)).array()
    check(AlarmWire.read(ByteArrayInputStream(frame(1504)),7)?.id==1504)
    check(runCatching{AlarmWire.read(ByteArrayInputStream(frame(1504,8)),7)}.isFailure)
    check(runCatching{AlarmWire.read(ByteArrayInputStream(frame(1504,size=32769)),7)}.isFailure)
    check(runCatching{AlarmWire.read(ByteArrayInputStream(frame(1422)),7)}.isFailure)
    check(runCatching{AlarmWire.read(ByteArrayInputStream(frame(1504).copyOf(10)),7)}.isFailure)
    println("Alarm tests: 21 checks passed")
}
