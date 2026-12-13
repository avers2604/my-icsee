package myicsee.core
import java.util.ArrayDeque

enum class AlarmKind { HUMAN, MOTION, OTHER }
enum class AlarmPolicy { OFF, HUMAN_ONLY, ALL;
    fun allows(kind: AlarmKind) = this == ALL || (this == HUMAN_ONLY && kind == AlarmKind.HUMAN)
}
data class AlarmEvent(val channel:Int?,val kind:AlarmKind,val active:Boolean,val receivedAtMs:Long)
/** Bounded session-local journal. Unknown channels are never inferred from ONVIF. */
class AlarmJournal(private val limit:Int=128) {
    private data class Key(val channel:Int?,val code:String?)
    private data class Seen(val active:Boolean,val elapsed:Long)
    private val seen=LinkedHashMap<Key,Seen>()
    private val entries=ArrayDeque<AlarmEvent>()
    init { require(limit in 1..256) }
    @Synchronized fun record(channel:Int?,code:String?,status:String,elapsedMs:Long,receivedAtMs:Long):AlarmEvent? {
        if(channel!=null&&channel !in 0..63 || elapsedMs<0 || receivedAtMs<0)return null
        if(code!=null&&!code.matches(Regex("[A-Za-z0-9_.-]{1,64}")))return null
        val active=when(status){"Start"->true;"Stop"->false;else->return null}
        val key=Key(channel,code)
        val old=seen[key]
        if(old!=null&&(elapsedMs<old.elapsed||old.active==active&&elapsedMs-old.elapsed<30000))return null
        seen.remove(key);seen[key]=Seen(active,elapsedMs)
        while(seen.size>256)seen.remove(seen.keys.first())
        val kind=when(code){"HumanDetect"->AlarmKind.HUMAN;"VideoMotion","MotionDetect"->AlarmKind.MOTION;else->AlarmKind.OTHER}
        val event=AlarmEvent(channel,kind,active,receivedAtMs)
        entries.addFirst(event);while(entries.size>limit)entries.removeLast()
        return event
    }
    @Synchronized fun snapshot():List<AlarmEvent> = entries.toList()
}
