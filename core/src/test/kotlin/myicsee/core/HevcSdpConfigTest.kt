package myicsee.core

fun main(){
    val origin="rtsp://192.168.1.20/live/"
    val fmt="sprop-vps=QAEMAf//AWAAAAMAkAAAAwAAAwA8lZgJ;sprop-sps=QgEBAWAAAAMAkAAAAwAAAwA8oAoIDxZZWaSTK8BaAgAAAwACAAADAAIQ;sprop-pps=RAHBcrRiQA=="
    fun parse(value:String)=HevcSdp.parse(origin,null,("v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=fmtp:96 "+value+"\r\na=control:track1\r\n").toByteArray())
    val tracks=parse(fmt)!!
    check(HevcConfig.fromNals(tracks.parameterSets)?.width==320)
    check(parse(fmt.substringBefore(";sprop-pps"))==null)
    check(parse(fmt.replace("RAHBcrRiQA==","QAEMAf//AWAAAAMAkAAAAwAAAwA8lZgJ"))==null)
    check(parse(fmt+";sprop-max-don-diff=1")==null)
    check(parse(fmt+";sprop-pps=RAHBcrRiQA==")==null)
    println("HEVC SDP parameter set fixtures passed")
}
