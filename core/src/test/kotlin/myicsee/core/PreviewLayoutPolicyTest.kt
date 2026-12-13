package myicsee.core
fun main(){
    check(PreviewLayoutPolicy.sideBySide(800,360))
    check(PreviewLayoutPolicy.sideBySide(480,320))
    check(!PreviewLayoutPolicy.sideBySide(479,320))
    check(!PreviewLayoutPolicy.sideBySide(360,800))
    check(!PreviewLayoutPolicy.sideBySide(600,600))
    check(!PreviewLayoutPolicy.sideBySide(800,0))
    check(PreviewLayoutPolicy.controls(false,false))
    check(!PreviewLayoutPolicy.controls(true,false))
    check(!PreviewLayoutPolicy.controls(false,true))
    check(!PreviewLayoutPolicy.controls(true,true))
    check(PreviewLayoutPolicy.immersive(true,false,true))
    check(!PreviewLayoutPolicy.immersive(true,true,true))
    check(!PreviewLayoutPolicy.immersive(true,false,false))
    check(!PreviewLayoutPolicy.immersive(false,false,true))
    println("PreviewLayoutPolicy: 14 checks passed")
}
