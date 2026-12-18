package myicsee.core

/** Never substitute another stream if the user-selected profile disappeared. */
fun <T> selectUniqueProfile(
    profiles: List<T>,
    token: String,
    tokenOf: (T) -> String,
): T? {
    if (token.isBlank()) return null
    return profiles.singleOrNull { tokenOf(it) == token }
}
