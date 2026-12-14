package myicsee.core

private data class CameraLabel(val name:String?,val host:String?)
fun main(){
    val cameras=listOf(CameraLabel("Гараж","192.168.1.2"),CameraLabel(null,"192.168.1.3"),CameraLabel("Дом",null))
    fun filter(query:String)=HomePolicy.filter(cameras,query,CameraLabel::name,CameraLabel::host)
    check(filter("   ")===cameras)
    check(filter(" ГАРАЖ ")==listOf(cameras[0]))
    check(filter("192.168.1")==cameras.take(2))
    check(filter("дом")==listOf(cameras[2]))
    check(filter("absent").isEmpty())
    println("Home filter checks passed")
}
