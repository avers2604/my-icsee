package myicsee.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import myicsee.core.AppearanceSettings
import myicsee.core.HomeTheme
import myicsee.core.PreviewRefresh
import java.io.IOException

// Single process-wide instance. Never migrate the encrypted camera vault or other preferences.
private val Context.appearanceDataStore by preferencesDataStore(
    name = "appearance_v2",
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, "appearance_v1", keysToMigrate = setOf("home_theme")))
    },
)

internal sealed interface AppearanceRead {
    data object Loading : AppearanceRead

    data object Failed : AppearanceRead

    data class Ready(
        val settings: AppearanceSettings,
    ) : AppearanceRead
}

internal class AppearanceStore(
    private val store: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.appearanceDataStore)

    val state: Flow<AppearanceRead> =
        store.data
            .map<Preferences, AppearanceRead> { prefs ->
                val values = prefs.asMap()
                AppearanceRead.Ready(AppearanceSettings.fromRaw(values[THEME], values[REFRESH]))
            }.catch { error ->
                // Do not overwrite or silently clear the file on a failed read.
                if (error is IOException) emit(AppearanceRead.Failed) else throw error
            }

    suspend fun setTheme(value: HomeTheme) {
        store.edit { it[THEME] = value.name }
    }

    suspend fun setRefresh(seconds: Int) {
        require(PreviewRefresh.interval(seconds) == seconds)
        store.edit { it[REFRESH] = seconds }
    }

    private companion object {
        val THEME = stringPreferencesKey("home_theme")
        val REFRESH = intPreferencesKey("preview_refresh_seconds")
    }
}
