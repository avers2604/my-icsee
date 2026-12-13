package myicsee.core

enum class HomeTheme { SYSTEM, LIGHT, DARK;
    fun dark(systemDark:Boolean):Boolean = when(this){SYSTEM->systemDark;LIGHT->false;DARK->true}
}
object HomePolicy {
    fun theme(raw:String?):HomeTheme = HomeTheme.entries.firstOrNull{it.name==raw}?:HomeTheme.SYSTEM
    fun matches(query:String,name:String?,host:String?):Boolean {
        val q=query.trim()
        return q.isEmpty()||name?.contains(q,ignoreCase=true)==true||host?.contains(q,ignoreCase=true)==true
    }
}
