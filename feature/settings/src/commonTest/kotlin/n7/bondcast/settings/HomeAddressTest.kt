package n7.bondcast.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeAddressTest {

    private val both = StreamSettings(
        host = "203.0.113.7",
        bondingEnabled = true,
        srtlaHost = "203.0.113.7",
        srtlaPort = 5001,
        homeHost = "192.168.31.133,10.0.0.5",
        telemetryPassword = "k7m2pqrs",
    )

    private val repository = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )

    private suspend fun saved() = repository.settings.first()

    @Test
    fun `из кода с двумя адресами получается один сервер`() {
        val server = both.homeServer!!
        assertEquals(listOf("192.168.31.133", "10.0.0.5"), server.hosts)
        assertEquals("203.0.113.7" to 5001, server.outsideHost to server.outsidePort)
        // дома роутер порты не меняет, поэтому там всегда свои порты сервера
        assertEquals(5000, server.homePort)
    }

    @Test
    fun `настроенный раньше телефон работает как раньше`() {
        assertNull(both.copy(homeHost = "").homeServer)
        assertFalse(both.copy(homeHost = "").usesLocalNetwork)
        assertNull(StreamSettings(host = "192.168.31.133", telemetryPassword = "k7m2pqrs").homeServer)
    }

    @Test
    fun `проверить сервер нечем и домашний адрес не нужен`() {
        assertNull(both.copy(telemetryPassword = "").homeServer)
        assertNull(both.copy(homeHost = "8.8.8.8").homeServer)
        assertNull(both.copy(homeHost = "203.0.113.7").homeServer)
        // Twitch напрямую: своего сервера нет
        assertNull(both.copy(twitchDirectEnabled = true).homeServer)
    }

    @Test
    fun `с двумя адресами доступ к домашней сети пригодится но не обязателен`() {
        assertTrue(both.usesLocalNetwork)
        assertFalse(both.needsLocalNetwork)
        val onlyHome = both.copy(srtlaHost = "192.168.31.133", homeHost = "")
        assertTrue(onlyHome.usesLocalNetwork)
        assertTrue(onlyHome.needsLocalNetwork)
    }

    @Test
    fun `сервер назвал новый адрес и остальное не тронуто`() = runTest {
        repository.save(both)
        repository.saveHome(both.homeServer!!, listOf("192.168.31.140"))
        assertEquals(both.copy(homeHost = "192.168.31.140"), saved())
    }

    @Test
    fun `только что введённый адрес новость не перезаписывает`() = runTest {
        // идёт эфир с прежними настройками, а человек в это время отсканировал новый код
        val known = both.homeServer!!
        repository.save(both.copy(homeHost = "192.168.31.150"))
        repository.saveHome(known, listOf("192.168.31.140"))
        assertEquals("192.168.31.150", saved().homeHost)
        // а от поиска с этим же адресом — принимает: он его уже проверил
        repository.saveHome(saved().homeServer!!, listOf("192.168.31.150", "192.168.31.140"))
        assertEquals("192.168.31.150,192.168.31.140", saved().homeHost)
    }

    @Test
    fun `выключенные мемы и их громкость запоминаются`() = runTest {
        assertEquals(true to 1f, saved().let { it.memesEnabled to it.memesVolume })
        repository.save(both.copy(memesEnabled = false, memesVolume = 0.4f))
        assertEquals(false to 0.4f, saved().let { it.memesEnabled to it.memesVolume })
    }

    @Test
    fun `донаты выключаются отдельно от мемов`() = runTest {
        repository.save(both.copy(donationsEnabled = false))
        assertEquals(false to true, saved().let { it.donationsEnabled to it.memesEnabled })
        repository.save(both.copy(memesEnabled = false))
        assertEquals(true to false, saved().let { it.donationsEnabled to it.memesEnabled })
        repository.save(both.copy(donationsVoice = false))
        assertEquals(false to true, saved().let { it.donationsVoice to it.donationsEnabled })
    }

    @Test
    fun `панель меняет только донаты`() = runTest {
        repository.save(both)
        repository.saveDonations(enabled = false, voice = null, volume = null, place = null)
        assertEquals(both.copy(donationsEnabled = false), saved())
        repository.saveDonations(enabled = null, voice = false, volume = 0.4f, place = null)
        assertEquals(both.copy(donationsEnabled = false, donationsVoice = false, memesVolume = 0.4f), saved())
        repository.saveDonations(enabled = null, voice = null, volume = null, place = CardPlace(0f, 0.25f))
        assertEquals(both.copy(donationsEnabled = false, donationsVoice = false, memesVolume = 0.4f, cardPlace = CardPlace(0f, 0.25f)), saved())
    }

    @Test
    fun `место мемов запоминается`() = runTest {
        assertEquals(MemePlace(), saved().memesPlace)
        repository.save(both.copy(memesPlace = MemePlace(1f, 0.25f, 0.3f)))
        assertEquals(MemePlace(1f, 0.25f, 0.3f), saved().memesPlace)
    }

    @Test
    fun `место карточки запоминается отдельно от мемов`() = runTest {
        assertEquals(CardPlace(0.5f, 0.9f), saved().cardPlace)
        repository.save(both.copy(cardPlace = CardPlace(1f, 0.25f)))
        assertEquals(CardPlace(1f, 0.25f) to MemePlace(), saved().let { it.cardPlace to it.memesPlace })
        // испорченное не уводит карточку из кадра
        repository.save(both.copy(cardPlace = CardPlace(Float.NaN, 7f)))
        assertEquals(CardPlace(0.5f, 1f), saved().cardPlace)
    }

    @Test
    fun `запоздалая новость не портит другие настройки`() = runTest {
        // уже отсканировали код другого сервера
        repository.save(both.copy(telemetryPassword = "другой"))
        repository.saveHome(both.homeServer!!, listOf("192.168.31.140"))
        assertEquals(both.homeHost, saved().homeHost)
        // или перешли на один адрес
        repository.save(both.copy(homeHost = ""))
        repository.saveHome(both.homeServer!!, listOf("192.168.31.140"))
        assertEquals("", saved().homeHost)
    }
}
