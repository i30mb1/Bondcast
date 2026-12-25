package n7.bondcast.settings

import n7.bondcast.home.HomeServer
import n7.bondcast.home.homeAddresses

public data class StreamSettings(
    /** Пусто — сервер ещё не подключали. */
    val host: String = "",
    val port: Int = 10080,
    val streamName: String = "phone",
    val passphrase: String = "",
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 24,
    // сервер всегда свой (SRS 6) и умеет HEVC, поэтому кодек не настраивается в UI
    val videoCodec: VideoCodec = VideoCodec.H265,
    val videoBitrateKbps: Int = 4500,
    /** Человек сам выбрал 4500: без этой отметки такое же число — просто умолчание, см. [hasOwnBitrate]. */
    val bitrateChosen: Boolean = false,
    val abrEnabled: Boolean = true,
    val minVideoBitrateKbps: Int = 800,
    /**
     * Буфер SRT (TSBPD), мс — он же почти вся задержка эфира: приёмник придерживает пакет
     * ровно на это время, чтобы успеть дождаться ретрансмиссии потерянного.
     *
     * 1000 вместо прежних 2000: замер на живом стеке показал, что задержка «стекло → OBS»
     * складывается почти целиком из двух буферов SRT (телефон→сервер и сервер→OBS), всё
     * остальное — десятки миллисекунд. Секунда покрывает 3-4 RTT сотового линка (150-250 мс),
     * то есть 2-3 попытки ретрансмиссии — запас, ниже которого падает уже устойчивость:
     * при переключении линков srtla нужен минимум RTT на обнаружение обрыва и повтор.
     */
    val latencyMs: Int = 1000,
    val bondingEnabled: Boolean = false,
    val srtlaHost: String = "",
    val srtlaPort: Int = 5000,
    /**
     * Домашние адреса сервера через запятую: приходят с QR-кодом, дальше сервер сам сообщает новые. Пусто — телефон
     * знает один адрес и ходит только на него.
     */
    val homeHost: String = "",
    /** Пульт OBS (obs-websocket v5): выключен — ни настроек, ни иконки на стрим-экране. */
    val obsEnabled: Boolean = false,
    val obsHost: String = "",
    val obsPort: Int = 4455,
    val obsPassword: String = "",
    /** Чат Twitch поверх экрана. channel пустой — свой канал залогиненного. */
    val chatEnabled: Boolean = false,
    val chatChannel: String = "",
    /** Последний чужой канал: между своим чатом и чужим переключаются, не набирая имя заново. */
    val chatOtherChannel: String = "",
    val chatShowNicknames: Boolean = true,
    val chatShowBadges: Boolean = true,
    /** Прятать сообщения-команды ботов (начинаются с «!»). */
    val chatHideCommands: Boolean = true,
    val chatFontSizeSp: Int = 14,
    val chatOpacityPercent: Int = 80,
    val chatMessageLimit: Int = 30,
    /** Сообщения выше середины оверлея гаснут по alpha к верху. */
    val chatFadeTopEnabled: Boolean = false,
    /** Стирать сообщения старше 30 секунд, независимо от лимита по количеству. */
    val chatAutoEraseEnabled: Boolean = false,
    /** Шагомер, запекаемый в кадр. Позиция — доли кадра (левый верхний угол рамки). */
    val stepsOverlayEnabled: Boolean = false,
    val stepsOverlayX: Float = 0.66f,
    val stepsOverlayY: Float = 0.1f,
    /**
     * База счётчика: показываем «сырое число с датчика минус база».
     *
     * 0 — показываем сырое число, то же, что в системном счётчике шагов; «Обнулить» записывает
     * сюда текущее показание датчика.
     */
    val stepsBaseline: Int = 0,
    /** Мемы за баллы канала Twitch. */
    val memesEnabled: Boolean = true,
    /** Громкость мемов и донатов из динамика, 0..1. */
    val memesVolume: Float = 1f,
    /** Где в кадре показывать мемы: одно место на все. */
    val memesPlace: MemePlace = MemePlace(),
    /** Показывать донаты в эфире. Выключены — копятся в списке. */
    val donationsEnabled: Boolean = true,
    /** Сообщения донатов читаются вслух. */
    val donationsVoice: Boolean = true,
    /** Где в кадре показывать карточку: одно место на донаты и сообщения за баллы. */
    val cardPlace: CardPlace = CardPlace(),
    val onboardingCompleted: Boolean = false,
    /** Переключатель «Новичок/Эксперт» в настройках — показывать ли продвинутые поля. */
    val expertMode: Boolean = false,
    /** Twitch напрямую по RTMP, без своего сервера — форсит H.264, бондинг недоступен. */
    val twitchDirectEnabled: Boolean = false,
    val twitchStreamKey: String = "",
    val twitchIngestUrl: String = "rtmp://live.twitch.tv/app",
    /** Отправлять данные об эфире (связь, битрейт, нагрев) на свой сервер. */
    val telemetryEnabled: Boolean = false,
    val telemetryPassword: String = "",
) {
    /** streamid в формате SRS: поток попадёт в live/<streamName>. */
    val streamId: String get() = "#!::r=live/$streamName,m=publish"
    val url: String get() = "srt://$host:$port"
    val twitchRtmpUrl: String get() = "${twitchIngestUrl.trimEnd('/')}/$twitchStreamKey"

    /** Куда слать данные об эфире: туда же, куда идёт сам эфир. У Twitch приёмника нет — null. */
    val telemetryAddress: TelemetryAddress?
        get() = when {
            twitchDirectEnabled -> null
            bondingEnabled -> TelemetryAddress(srtlaHost.trim(), srtlaPort)
            else -> TelemetryAddress(host.trim(), TELEMETRY_PORT)
        }?.takeIf { it.host.isNotEmpty() }

    /**
     * Тот же сервер в домашней сети. null — домашнего адреса нет или проверить его нечем: без пароля чужое устройство не
     * отличить от своего сервера, а вслепую туда не ходим.
     */
    val homeServer: HomeServer?
        get() {
            val outside = telemetryAddress ?: return null
            val hosts = homeAddresses(homeHost) - outside.host
            if (hosts.isEmpty() || telemetryPassword.isEmpty()) return null
            return HomeServer(hosts, outside.host, outside.port, telemetryPassword)
        }
}

public data class TelemetryAddress(val host: String, val port: Int)

/** Порт приёма данных об эфире — тот же номер, что у бондинга, но TCP. */
public const val TELEMETRY_PORT: Int = 5000
