package myicsee.core

enum class DetectionKind { PERSON, OTHER }
data class NormalizedBox(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    internal fun valid() = listOf(left,top,right,bottom).all { it.isFinite() && it in 0f..1f } && right>left && bottom>top
    internal fun overlaps(other:NormalizedBox):Boolean {
        val intersection = (minOf(right,other.right)-maxOf(left,other.left)).coerceAtLeast(0f) *
            (minOf(bottom,other.bottom)-maxOf(top,other.top)).coerceAtLeast(0f)
        val union = (right-left)*(bottom-top)+(other.right-other.left)*(other.bottom-other.top)-intersection
        return union>0f && intersection/union>=0.3f
    }
}
data class LocalDetection(val kind:DetectionKind,val confidence:Float,val box:NormalizedBox)
enum class PersonState { UNAVAILABLE, ABSENT, CONFIRMING, PRESENT, AMBIGUOUS }
data class PersonObservation(val state:PersonState,val box:NormalizedBox?=null)

/** Single-owner policy for an explicitly started, foreground, single-lens session.
 * No image storage, identity, network calls, or actuator commands. Times are monotonic milliseconds.
 */
class LocalPersonGate {
    private var epoch = 0L
    private var running = false
    private var lastFrame = -1L
    private var lastNow = -1L
    private var firstMatch = -1L
    private var count = 0
    private var previous:NormalizedBox? = null
    private var result = PersonObservation(PersonState.UNAVAILABLE)

    fun start(newEpoch:Long) {
        require(newEpoch>epoch)
        epoch=newEpoch;running=true;lastFrame=-1;lastNow=-1
        clear()
    }
    fun stop() { running=false;clear() }
    private fun clear(state:PersonState=PersonState.UNAVAILABLE):PersonObservation {
        count=0;previous=null;firstMatch=-1
        result=PersonObservation(state)
        return result
    }
    internal fun invalidate(frameEpoch:Long,nowMs:Long):PersonObservation {
        if(!running || frameEpoch!=epoch)return PersonObservation(PersonState.UNAVAILABLE)
        if(nowMs>=0 && nowMs>=lastNow)lastNow=nowMs
        return clear()
    }
    fun current(nowMs:Long):PersonObservation {
        if(!running || nowMs<0 || nowMs<lastNow) return clear()
        lastNow=nowMs
        if(lastFrame<0 || nowMs-lastFrame>500) return clear()
        return result
    }
    fun observe(frameEpoch:Long,capturedMs:Long,nowMs:Long,detections:List<LocalDetection>):PersonObservation {
        if(!running || frameEpoch!=epoch) return PersonObservation(PersonState.UNAVAILABLE)
        if(nowMs<0 || nowMs<lastNow) return clear()
        lastNow=nowMs
        if(capturedMs<0 || capturedMs>nowMs || capturedMs<=lastFrame || nowMs-capturedMs>500) return clear()
        if(lastFrame>=0 && capturedMs-lastFrame>500)clear()
        lastFrame=capturedMs
        if(detections.size>64 || detections.any{!it.confidence.isFinite() || it.confidence !in 0f..1f || !it.box.valid()}) return clear()
        val people=detections.filter{it.kind==DetectionKind.PERSON && it.confidence>=0.75f}
        if(people.isEmpty())return clear(PersonState.ABSENT)
        if(people.size!=1)return clear(PersonState.AMBIGUOUS)
        val box=people.single().box
        if(previous?.overlaps(box)!=true || (count<3 && capturedMs-firstMatch>1000)){
            count=0;firstMatch=capturedMs
        }
        previous=box;count=minOf(count+1,3)
        result=if(count==3)PersonObservation(PersonState.PRESENT,box) else PersonObservation(PersonState.CONFIRMING)
        return result
    }
}
