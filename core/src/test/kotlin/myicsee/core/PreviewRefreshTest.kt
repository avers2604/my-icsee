package myicsee.core
fun main(){
    check(PreviewRefresh.interval(30)==30)
    check(PreviewRefresh.interval(60)==60)
    check(PreviewRefresh.interval(120)==120)
    check(PreviewRefresh.interval(0)==60)
    check(PreviewRefresh.interval(-1)==60)
    check(PreviewRefresh.interval(15)==60)
    check(PreviewRefresh.canRefresh(true,true,true,false,false))
    check(!PreviewRefresh.canRefresh(false,true,true,false,false))
    check(!PreviewRefresh.canRefresh(true,false,true,false,false))
    check(!PreviewRefresh.canRefresh(true,true,false,false,false))
    check(!PreviewRefresh.canRefresh(true,true,true,true,false))
    check(!PreviewRefresh.canRefresh(true,true,true,false,true))
    check(PreviewRefresh.delayMillis(120)==120000L)
    check(PreviewRefresh.delayMillis(Int.MAX_VALUE)==60000L)
    println("PreviewRefresh: 14 checks passed")
}
