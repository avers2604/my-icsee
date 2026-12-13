package myicsee.core

fun main() {
    data class Profile(val id: String, val label: String)
    val main = Profile("main", "Main")
    val sub = Profile("sub", "Sub")
    check(selectUniqueProfile(listOf(main, sub), "sub") { it.id } == sub)
    check(selectUniqueProfile(listOf(main), "sub") { it.id } == null)
    check(selectUniqueProfile(listOf(main, main.copy(label = "Duplicate")), "main") { it.id } == null)
    check(selectUniqueProfile(listOf(Profile("", "Invalid")), "") { it.id } == null)
    println("Profile selection checks passed")
}
