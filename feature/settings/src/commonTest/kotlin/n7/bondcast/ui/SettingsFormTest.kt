package n7.bondcast.ui

import n7.bondcast.qr.QrPayload
import n7.bondcast.settings.MissingDestination
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.forAir
import n7.bondcast.settings.missingDestination
import n7.bondcast.settings.usesBonding
import n7.bondcast.settings.usesObs
import n7.bondcast.settings.usesObsDirectly
import n7.bondcast.settings.usesObsServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsFormTest {

    private val saved = StreamSettings(
        host = "203.0.113.5",
        bondingEnabled = true,
        srtlaHost = "203.0.113.5",
        obsHost = "203.0.113.5",
        width = 1280,
        height = 720,
        fps = 60,
        videoBitrateKbps = 9000,
        latencyMs = 2000,
        expertMode = true,
    )

    @Test
    fun `ничего не тронули и ничего не поменялось`() {
        assertEquals(saved, SettingsForm(saved).build())
    }

    @Test
    fun `новичок уходит без своих чисел а с экспертом они возвращаются`() {
        val novice = SettingsForm(saved).apply { expertMode = false }.build()
        assertEquals(1920, novice.forAir().width)
        assertEquals(24, novice.forAir().fps)
        assertEquals(StreamSettings().forAir().videoBitrateKbps, novice.forAir().videoBitrateKbps)

        val back = SettingsForm(novice).apply { expertMode = true }.build()
        assertEquals(saved, back)
        assertEquals(saved, back.forAir())
    }

    @Test
    fun `опечатка в одном поле не отменяет остальные`() {
        val built = SettingsForm(saved).apply {
            bitrate = "12"
            activePort = "порт"
            streamName = "kitchen"
        }.build()
        assertEquals(9000, built.videoBitrateKbps)
        assertEquals(5000, built.srtlaPort)
        assertEquals("kitchen", built.streamName)
    }

    @Test
    fun `стёртые адрес и имя остаются прежними`() {
        val built = SettingsForm(saved).apply { host = " "; streamName = "" }.build()
        assertEquals("203.0.113.5", built.host)
        assertEquals("phone", built.streamName)
    }

    @Test
    fun `сходил в твич и вернулся на свой сервер без потерь`() {
        val own = saved.copy(obsEnabled = true, expertMode = false)
        val twitch = SettingsForm(own).apply { twitchDirect = true; twitchStreamKey = "key" }.build()
        assertTrue(twitch.twitchDirectEnabled)
        assertFalse(twitch.usesBonding)
        assertFalse(twitch.usesObs)

        val back = SettingsForm(twitch).apply { twitchDirect = false }.build()
        assertEquals(own.copy(twitchStreamKey = "key"), back)
        assertTrue(back.usesBonding)
        assertTrue(back.usesObs)
    }

    @Test
    fun `пульт идёт через сервер а на другой компьютер напрямую`() {
        val auto = saved.copy(telemetryPassword = "k7m2pqrs", homeHost = "192.168.31.133", expertMode = false)
        assertTrue(auto.usesObsServer)
        // код из OBS на том же компьютере ничего не меняет
        val same = SettingsForm(auto).apply { apply(QrPayload.ObsConnect("192.168.31.133", 4455, "p")) }.build()
        assertTrue(same.usesObsServer)
        val other = SettingsForm(auto).apply { apply(QrPayload.ObsConnect("192.168.31.77", 4455, "p")) }.build()
        assertFalse(other.usesObsServer)
        assertTrue(other.usesObsDirectly)
        assertEquals("192.168.31.77", other.obsHost)
        // «Вручную» прямое подключение включают сами
        assertTrue(same.copy(expertMode = true).usesObsDirectly)
        assertTrue(auto.copy(expertMode = true).usesObsServer)
    }

    @Test
    fun `твич без ключа остаётся выбранным и говорит чего не хватает`() {
        val twitch = SettingsForm(saved).apply { twitchDirect = true }.build()
        assertTrue(twitch.twitchDirectEnabled)
        assertEquals(MissingDestination.TWITCH_KEY, twitch.missingDestination)
        assertNull(twitch.copy(twitchStreamKey = "key").missingDestination)
    }

    @Test
    fun `без сервера поле адреса пустое и в эфир идти некуда`() {
        val form = SettingsForm(StreamSettings())
        assertEquals("", form.host)
        assertFalse(form.hostErased)
        assertEquals(MissingDestination.SERVER, form.build().missingDestination)
        form.host = "203.0.113.9"
        assertNull(form.build().missingDestination)
        assertTrue(SettingsForm(saved).apply { host = "" }.hostErased)
    }

    @Test
    fun `чего на экране нет остаётся как поменяла панель`() {
        val now = saved.copy(donationsEnabled = false, donationsVoice = false, memesVolume = 0.2f)
        val built = SettingsForm(saved).apply { streamName = "kitchen" }.build(now)
        assertEquals(now.copy(streamName = "kitchen"), built)
    }

    @Test
    fun `набранное переживает поворот`() {
        val form = SettingsForm(saved).apply { host = "198.51.100.7"; telemetryEnabled = true; expertMode = false }
        val turned = SettingsForm(saved).apply { restore(form.save()) }
        assertEquals(form.build(), turned.build())
    }

    @Test
    fun `код панели включает данные об эфире а без пароля не трогает`() {
        val fresh = SettingsForm(saved)
        assertTrue(fresh.apply(QrPayload.ServerConfig(host = "203.0.113.5", telemetryPassword = "k7m2")))
        assertTrue(fresh.build().telemetryEnabled)
        assertEquals("k7m2", fresh.build().telemetryPassword)
        val old = SettingsForm(saved)
        assertTrue(old.apply(QrPayload.ServerConfig(host = "203.0.113.5")))
        assertFalse(old.build().telemetryEnabled)
    }

    @Test
    fun `чужой код ничего не меняет`() {
        val form = SettingsForm(saved)
        assertFalse(form.apply(QrPayload.Unknown("https://example.com")))
        assertEquals(saved, form.build())
    }

    @Test
    fun `итог про сервер`() {
        val secret = saved.copy(telemetryPassword = "p")
        assertEquals(ServerSummary.NOT_SET, serverSummary(StreamSettings(), true, null))
        assertEquals(ServerSummary.UNCHECKED, serverSummary(saved, true, null))
        assertEquals(ServerSummary.UNCHECKED, serverSummary(secret, false, null))
        assertEquals(ServerSummary.CHECKING, serverSummary(secret, true, null))
        assertEquals(ServerSummary.CONNECTED, serverSummary(secret, true, TelemetryCheck.OK))
        // эфиру пароль данных не нужен, пугать нечем
        assertEquals(ServerSummary.OLD_CODE, serverSummary(secret, true, TelemetryCheck.WRONG_PASSWORD))
        assertEquals(ServerSummary.NO_ANSWER, serverSummary(secret, true, TelemetryCheck.NO_ANSWER))
    }

    @Test
    fun `нетронутый битрейт показывает потолок автоматики и остаётся автоматическим`() {
        val auto = StreamSettings(expertMode = true)
        val form = SettingsForm(auto)
        assertTrue(form.bitrateAuto)
        assertEquals(auto.forAir().videoBitrateKbps.toString(), form.bitrate)
        assertEquals(auto, form.build())
        form.twitchDirect = true
        assertEquals("4500", form.bitrate)
    }

    @Test
    fun `выбранные 4500 остаются своими и возвращаются к автоматике по просьбе`() {
        val form = SettingsForm(StreamSettings(expertMode = true))
        form.bitrate = "4500"
        assertFalse(form.bitrateAuto)
        assertEquals(4500, form.build().forAir().videoBitrateKbps)
        assertTrue(SettingsForm(form.build()).run { !bitrateAuto && bitrate == "4500" })
        form.resetBitrate()
        assertEquals(StreamSettings(expertMode = true), form.build())
    }

    @Test
    fun `стёртое поле битрейта остаётся пустым и ничего не меняет`() {
        val form = SettingsForm(StreamSettings(expertMode = true))
        form.bitrate = ""
        assertEquals("", form.bitrate)
        assertFalse(form.bitrateValid)
        assertEquals(StreamSettings(expertMode = true), form.build())
    }
}
