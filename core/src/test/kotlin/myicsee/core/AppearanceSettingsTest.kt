package myicsee.core

fun main() {
    check(AppearanceSettings.fromRaw(null,null)==AppearanceSettings(HomeTheme.SYSTEM,60))
    check(AppearanceSettings.fromRaw("DARK",30)==AppearanceSettings(HomeTheme.DARK,30))
    check(AppearanceSettings.fromRaw("LIGHT",120)==AppearanceSettings(HomeTheme.LIGHT,120))
    check(AppearanceSettings.fromRaw("dark",45)==AppearanceSettings(HomeTheme.SYSTEM,60))
    check(AppearanceSettings.fromRaw(true,"30")==AppearanceSettings(HomeTheme.SYSTEM,60))
    check(AppearanceSettings.fromRaw("SYSTEM",30L)==AppearanceSettings(HomeTheme.SYSTEM,60))
    check(AppearanceSettings.fromRaw("DARK",Int.MAX_VALUE).refreshSeconds==60)
    println("AppearanceSettings: all checks passed")
}
