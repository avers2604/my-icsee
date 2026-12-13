package myicsee.core
fun main(){
    check(HomePolicy.theme(null)==HomeTheme.SYSTEM)
    check(HomePolicy.theme("DARK")==HomeTheme.DARK)
    check(HomePolicy.theme("LIGHT")==HomeTheme.LIGHT)
    check(HomePolicy.theme("invalid")==HomeTheme.SYSTEM)
    check(HomeTheme.SYSTEM.dark(true))
    check(!HomeTheme.SYSTEM.dark(false))
    check(HomeTheme.DARK.dark(false))
    check(!HomeTheme.LIGHT.dark(true))
    check(HomePolicy.matches(" ГАРАЖ ","Гараж",null))
    check(HomePolicy.matches("192.168",null,"192.168.1.1"))
    check(HomePolicy.matches(" ",null,null))
    check(!HomePolicy.matches("garage",null,null))
    check(!HomePolicy.matches("other","Гараж","192.168.1.1"))
    println("HomePolicy: 13 checks passed")
}
