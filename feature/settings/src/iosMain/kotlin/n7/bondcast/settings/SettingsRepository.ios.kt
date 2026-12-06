package n7.bondcast.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path.Companion.toPath
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/** Настройки эфира на iOS: файл DataStore в Documents приложения. */
@OptIn(ExperimentalForeignApi::class)
public fun SettingsRepository(): SettingsRepository {
    val documents: NSURL = NSFileManager.defaultManager.URLForDirectory(
        directory = NSDocumentDirectory,
        inDomain = NSUserDomainMask,
        appropriateForURL = null,
        create = true,
        error = null,
    ) ?: error("Нет папки Documents")
    val path = requireNotNull(documents.path) + "/$SETTINGS_STORE_NAME.preferences_pb"
    return SettingsRepository(PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() }))
}
