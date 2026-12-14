package myicsee.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import myicsee.core.AppearanceSettings
import myicsee.core.HomeTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class AppearanceStoreTest {
    @Test fun persistsIndependentValuesAndRejectsInvalidStoredTypes() {
        runBlocking {
            val dir=Files.createTempDirectory("appearance-test").toFile()
            val file=dir.resolve("appearance.preferences_pb")
            suspend fun withStore(block:suspend (androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,AppearanceStore)->Unit){
                val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
                try{
                    val data=PreferenceDataStoreFactory.create(scope=scope,produceFile={file})
                    block(data,AppearanceStore(data))
                }finally{scope.coroutineContext[Job]!!.cancelAndJoin()}
            }
            try{
                withStore{_,store->
                    assertEquals(AppearanceRead.Ready(AppearanceSettings()),store.state.first())
                    store.setTheme(HomeTheme.DARK)
                    store.setRefresh(120)
                    assertEquals(AppearanceRead.Ready(AppearanceSettings(HomeTheme.DARK,120)),store.state.first())
                }
                withStore{data,store->
                    assertEquals(AppearanceRead.Ready(AppearanceSettings(HomeTheme.DARK,120)),store.state.first())
                    data.edit{
                        it[booleanPreferencesKey("home_theme")]=true
                        it[stringPreferencesKey("preview_refresh_seconds")]="30"
                    }
                    assertEquals(AppearanceRead.Ready(AppearanceSettings()),store.state.first())
                    store.setTheme(HomeTheme.LIGHT)
                    assertEquals(AppearanceRead.Ready(AppearanceSettings(HomeTheme.LIGHT,60)),store.state.first())
                }
            }finally{dir.deleteRecursively()}
        }
    }
}
