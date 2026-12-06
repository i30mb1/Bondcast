package n7.bondcast.settings

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore

private val Context.dataStore by preferencesDataStore(name = SETTINGS_STORE_NAME)

/** Настройки эфира на Android — тот же файл DataStore, что и до перехода на KMP. */
public fun SettingsRepository(context: Context): SettingsRepository = SettingsRepository(context.applicationContext.dataStore)
