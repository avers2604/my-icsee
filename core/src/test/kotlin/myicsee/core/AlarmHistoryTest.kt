package myicsee.core
fun main(){
    val now=1_000_000_000L
    val human=AlarmEvent(0,AlarmKind.HUMAN,true,now)
    val motion=AlarmEvent(1,AlarmKind.MOTION,false,now-1)
    val unknown=AlarmEvent(null,AlarmKind.OTHER,true,now-2)
    val all=listOf(human,motion,unknown)
    check(AlarmHistory.decode(AlarmHistory.encode(all,now),now)==all)
    check(AlarmHistory.filter(all,AlarmKind.HUMAN,null)==listOf(human))
    check(AlarmHistory.filter(all,null,1)==listOf(motion))
    check(AlarmHistory.filter(all,AlarmKind.HUMAN,1).isEmpty())
    check(AlarmHistory.filter(all,null,-1)==listOf(unknown))
    check(AlarmHistory.retain(listOf(human.copy(receivedAtMs=now-AlarmHistory.AGE-1)),now).isEmpty())
    check(AlarmHistory.retain(listOf(human.copy(receivedAtMs=now+1)),now).isEmpty())
    check(AlarmHistory.retain(List(300){human.copy(receivedAtMs=now-it)},now).size==256)
    check(AlarmHistory.retain(listOf(motion,human),now)==listOf(human,motion))
    check(AlarmHistory.decode("1|64|HUMAN|1",now).isEmpty())
    check(AlarmHistory.decode("1|0|HUMAN|2",now).isEmpty())
    check(AlarmHistory.decode("1|0|UNKNOWN|1",now).isEmpty())
    check(AlarmHistory.decode("x".repeat(20000),now).isEmpty())
    check(AlarmHistory.decode("",now).isEmpty())
    println("AlarmHistory: 14 checks passed")
}
