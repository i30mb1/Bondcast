package n7.bondcast.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Прежние версии сохраняли адрес эмулятора тем, кто сервер ни разу не подключал. */
class OldDefaultAddressTest {

    private val old = "10.0.2.2"
    private val untouched = arrayOf<Preferences.Pair<*>>(
        stringPreferencesKey("host") to old,
        stringPreferencesKey("srtla_host") to old,
        stringPreferencesKey("obs_host") to old,
    )

    private fun repository(vararg saved: Preferences.Pair<*>) = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(preferencesOf(*saved))
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )

    @Test
    fun `никем не выбранный адрес пропадает`() = runTest {
        val read = repository(*untouched).settings.first()
        assertEquals(listOf("", "", ""), listOf(read.host, read.srtlaHost, read.obsHost))
        assertEquals(MissingDestination.SERVER, read.missingDestination)
    }

    @Test
    fun `такой же адрес из кода остаётся`() = runTest {
        val read = repository(*untouched, booleanPreferencesKey("bonding_enabled") to true).settings.first()
        assertEquals(old, read.srtlaHost)
    }

    @Test
    fun `вписанный руками остаётся`() = runTest {
        val repository = repository(*untouched)
        repository.save(repository.settings.first().copy(host = old))
        assertEquals(old, repository.settings.first().host)
    }
}
