package n7.bondcast.ui

import n7.bondcast.qr.QrPayload
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.forAir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        assertEquals(4500, novice.forAir().videoBitrateKbps)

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
    fun `твич без ключа не отбирает свой сервер`() {
        val form = SettingsForm(saved).apply { twitchDirect = true }
        assertFalse(form.build().twitchDirectEnabled)
        assertTrue(form.build().bondingEnabled)
        form.twitchStreamKey = "key"
        assertTrue(form.build().twitchDirectEnabled)
        assertFalse(form.build().bondingEnabled)
    }

    @Test
    fun `набранное переживает поворот`() {
        val form = SettingsForm(saved).apply { host = "198.51.100.7"; telemetryEnabled = true; expertMode = false }
        val turned = SettingsForm(saved).apply { restore(form.save()) }
        assertEquals(form.build(), turned.build())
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
}
