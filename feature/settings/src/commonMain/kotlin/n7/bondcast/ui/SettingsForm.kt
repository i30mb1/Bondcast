package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import n7.bondcast.qr.QrPayload
import n7.bondcast.settings.ServerAddresses
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.VideoCodec
import n7.bondcast.settings.forAir
import n7.bondcast.settings.serverAddresses

/**
 * Что набрано на экране настроек, пока не сохранено.
 *
 * Отдельно от экрана: у новичка половины полей не видно, и сохраниться они обязаны как были. Поэтому [build] отвечает всегда,
 * а не «когда всё верно»: поле с ошибкой остаётся прежним, остальные сохраняются. Раньше одна опечатка в битрейте молча
 * отменяла и новый адрес, и имя стрима.
 */
@Stable
internal class SettingsForm(private val initial: StreamSettings) {

    private val fields = ArrayList<MutableState<out Any>>()

    private fun <T : Any> field(value: T): MutableState<T> = mutableStateOf(value).also { fields += it }

    // один адрес на всё: SRT-сервер и srtla_rec живут на одной машине, и OBS обычно там же
    var host by field(initial.serverAddresses().host)
    var homeHost by field(initial.homeHost)
    var obsHost by field(initial.serverAddresses().obsHost)
    var port by field(initial.port.toString())
    var srtlaPort by field(initial.srtlaPort.toString())
    var streamName by field(initial.streamName)
    var passphrase by field(initial.passphrase)
    private var savedBitrate by field(initial.videoBitrateKbps.toString())
    private var bitrateChosen by field(initial.bitrateChosen)
    var latency by field(initial.latencyMs.toString())
    var is1080p by field(initial.width >= 1920)
    var is60fps by field(initial.fps >= 60)
    var bonding by field(initial.bondingEnabled)
    var obsEnabled by field(initial.obsEnabled)
    var obsPort by field(initial.obsPort.toString())
    var obsPassword by field(initial.obsPassword)
    var twitchDirect by field(initial.twitchDirectEnabled)
    var twitchStreamKey by field(initial.twitchStreamKey)
    var twitchIngestUrl by field(initial.twitchIngestUrl)
    var telemetryEnabled by field(initial.telemetryEnabled)
    var telemetryPassword by field(initial.telemetryPassword)
    var expertMode by field(initial.expertMode)

    /** Порт, который работает сейчас: бондинг шлёт на srtla_rec, иначе напрямую на SRT. */
    var activePort: String
        get() = if (bonding) srtlaPort else port
        set(value) = if (bonding) srtlaPort = value else port = value

    /** Что стоит в поле битрейта: своё число, а пока его не выбрали — потолок автоматики. Любая правка делает число своим. */
    var bitrate: String
        get() = if (bitrateAuto) withBitrate().forAir().videoBitrateKbps.toString() else savedBitrate
        set(value) {
            savedBitrate = value
            bitrateChosen = true
        }

    /** Потолок выбирает приложение. */
    val bitrateAuto: Boolean get() = !bitrateChosen && savedBitrate == StreamSettings().videoBitrateKbps.toString()

    fun resetBitrate() {
        savedBitrate = StreamSettings().videoBitrateKbps.toString()
        bitrateChosen = false
    }

    /** Опечатка прежнего выбора не меняет. */
    private fun withBitrate(): StreamSettings {
        val typed = savedBitrate.inside(BITRATES)
        return initial.copy(
            expertMode = true,
            twitchDirectEnabled = twitchDirect,
            videoBitrateKbps = typed ?: initial.videoBitrateKbps,
            bitrateChosen = if (typed != null) bitrateChosen else initial.bitrateChosen,
        )
    }

    /** Адрес был, а теперь стёрт. Пустое поле у того, кто сервер ещё не подключал, — не ошибка. */
    val hostErased: Boolean get() = host.isBlank() && initial.serverAddresses().host.isNotBlank()
    val activePortValid: Boolean get() = activePort.port() != null
    val obsPortValid: Boolean get() = obsPort.port() != null
    val bitrateValid: Boolean get() = savedBitrate.inside(BITRATES) != null
    val latencyValid: Boolean get() = latency.inside(20..8_000) != null

    /** @param now что сохранено сейчас: чего на экране нет, тем временем могла поменять панель. */
    fun build(now: StreamSettings = initial): StreamSettings {
        val server = host.trim().ifEmpty { initial.serverAddresses().host }
        return now.copy(
            host = server,
            port = port.port() ?: initial.port,
            streamName = streamName.trim().ifEmpty { initial.streamName },
            passphrase = passphrase,
            width = if (is1080p) 1920 else 1280,
            height = if (is1080p) 1080 else 720,
            fps = if (is60fps) 60 else 24,
            // сервер свой и всегда умеет H.265 — меню кодека не показываем
            videoCodec = VideoCodec.H265,
            videoBitrateKbps = withBitrate().videoBitrateKbps,
            bitrateChosen = withBitrate().bitrateChosen,
            latencyMs = latency.inside(20..8_000) ?: initial.latencyMs,
            // с Twitch напрямую бондинг и пульт OBS не работают, но запоминаются: заглянул в Twitch и вернулся — всё на месте
            bondingEnabled = bonding,
            srtlaHost = server,
            srtlaPort = srtlaPort.port() ?: initial.srtlaPort,
            homeHost = homeHost.trim(),
            obsEnabled = obsEnabled,
            obsHost = obsHost.trim().ifEmpty { server },
            obsPort = obsPort.port() ?: initial.obsPort,
            obsPassword = obsPassword,
            // и без ключа: выбор человека молча не отменяем, чего не хватает — скажет экран эфира
            twitchDirectEnabled = twitchDirect,
            twitchStreamKey = twitchStreamKey.trim(),
            twitchIngestUrl = twitchIngestUrl.trim().ifEmpty { initial.twitchIngestUrl },
            telemetryEnabled = telemetryEnabled,
            telemetryPassword = telemetryPassword.trim(),
            expertMode = expertMode,
        )
    }

    /** false — код не наш. */
    fun apply(code: QrPayload): Boolean {
        when (code) {
            is QrPayload.ObsConnect -> {
                changeAddresses { withObsCode(code.host) }
                obsPort = code.port.toString()
                obsPassword = code.password
                obsEnabled = true
            }

            is QrPayload.ServerConfig -> {
                (code.host ?: code.srtlaHost)?.let {
                    // и пустой домашний тоже: прежний был от другого сервера
                    changeAddresses { withServerCode(it, code.homeHost, carriesObs = code.obsPort != null || code.obsPassword != null) }
                }
                code.port?.let { port = it.toString() }
                code.srtlaPort?.let { srtlaPort = it.toString() }
                code.streamName?.let { streamName = it }
                code.passphrase?.let { passphrase = it }
                code.bonding?.let { bonding = it }
                code.obsPort?.let {
                    obsPort = it.toString()
                    obsEnabled = true
                }
                code.obsPassword?.let {
                    obsPassword = it
                    obsEnabled = true
                }
                // код своей панели включает и отправку: данные идут только на этот же компьютер, а переключатель остаётся на виду
                code.telemetryPassword?.let {
                    telemetryPassword = it
                    telemetryEnabled = true
                }
            }

            is QrPayload.Unknown -> return false
        }
        return true
    }

    private fun changeAddresses(change: ServerAddresses.() -> ServerAddresses) {
        val changed = ServerAddresses(host.trim(), homeHost.trim(), obsHost.trim()).change()
        host = changed.host
        homeHost = changed.homeHost
        obsHost = changed.obsHost
    }

    fun save(): List<Any> = fields.map { it.value }

    @Suppress("UNCHECKED_CAST")
    fun restore(values: List<Any>) {
        if (values.size != fields.size) return
        fields.forEachIndexed { i, field -> (field as MutableState<Any>).value = values[i] }
    }
}

/** Набранное переживает поворот и складывание. */
@Composable
internal fun rememberSettingsForm(initial: StreamSettings): SettingsForm = rememberSaveable(
    saver = listSaver(save = { it.save() }, restore = { SettingsForm(initial).apply { restore(it) } }),
) { SettingsForm(initial) }

private val BITRATES = 500..20_000

private fun String.inside(range: IntRange): Int? = trim().toIntOrNull()?.takeIf { it in range }

private fun String.port(): Int? = inside(1..65535)
