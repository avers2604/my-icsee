package myicsee.core
fun main(){
    check(CardPreviewPolicy.size(1920,1080)==(480 to 270))
    check(CardPreviewPolicy.size(1080,1920)==(270 to 480))
    check(CardPreviewPolicy.size(640,640)==(480 to 480))
    check(CardPreviewPolicy.size(320,180)==(320 to 180))
    check(CardPreviewPolicy.size(8192,1)==(480 to 1))
    check(CardPreviewPolicy.size(1,8192)==(1 to 480))
    check(CardPreviewPolicy.size(0,1080)==null)
    check(CardPreviewPolicy.size(1920,-1)==null)
    check(CardPreviewPolicy.size(8193,1080)==null)
    check(CardPreviewPolicy.validLens(0,false))
    check(CardPreviewPolicy.validLens(1,true))
    check(!CardPreviewPolicy.validLens(1,false))
    check(!CardPreviewPolicy.validLens(2,true))
    println("CardPreviewPolicy: 13 checks passed")
}
