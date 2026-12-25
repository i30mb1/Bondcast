package n7.bondcast.ios

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIView

/**
 * Видеотракт iOS: камера → VideoToolbox → MPEG-TS → SRT (или RTMP напрямую в Twitch).
 *
 * Реализует Swift (iosApp/Bondcast/HaishinMediaBridge.swift) поверх HaishinKit и передаёт в
 * [BondcastApp.onLaunch]. Из Kotlin эта библиотека не видна: она на Swift, а Kotlin/Native
 * понимает только Objective-C. Всё остальное — контроллер эфира, бондинг, ABR, экраны — общий
 * код с Android, мост только «везёт кадры».
 *
 * Методы с колбэком отвечают ровно один раз: `null` — получилось, иначе текст ошибки.
 * Колбэк можно звать с любого потока. Suspend-функцию Swift реализовать не может, поэтому так.
 */
public interface MediaBridge {

    /** Камеры для переключателя: фронтальная и тыловые (широкая, ультраширокая, теле). */
    public fun cameras(): List<BridgeCamera>

    /** Открыть камеру [id] (и микрофон, если ещё не открыт). */
    public fun selectCamera(id: String, done: (String?) -> Unit)

    /** Вид с превью. Один на всё приложение: экран вставляет его в разметку и вынимает обратно. */
    public fun previewView(): UIView

    /**
     * Показывать кадры на экране или нет. Выключенное превью снимается с выходов видеотракта
     * целиком — иначе кадры всё равно обрабатывались бы на GPU, и выключение ради охлаждения
     * почти ничего бы не давало.
     */
    public fun setPreviewEnabled(enabled: Boolean)

    /** Возможности текущей камеры; меняются после [selectCamera]. */
    public fun capabilities(): BridgeCameraCapabilities

    /** Поправка экспозиции, EV. */
    public fun setExposureBias(ev: Float)

    public fun setAeAwbLock(locked: Boolean)

    /** Автоусиление при слабом свете (`automaticallyEnablesLowLightBoostWhenAvailable`). */
    public fun setLowLightBoost(enabled: Boolean)

    public fun setStabilization(enabled: Boolean)

    /** Настроить кодер. Зовётся до [connect] и каждый раз, когда поменялись настройки. */
    public fun configure(config: BridgeVideoConfig, done: (String?) -> Unit)

    /** Подключиться и начать отправку. */
    public fun connect(target: BridgeTarget, done: (String?) -> Unit)

    /** Остановить отправку и закрыть соединение. Камера и превью продолжают работать. */
    public fun disconnect(done: () -> Unit)

    /**
     * Эфир начат ([wanted]) или закончен совсем. Обрыв с переподключением сюда не входит: окошко «картинки в картинке»
     * держит свёрнутое приложение живым, и закрыть его посреди обрыва — значит не дать эфиру вернуться.
     */
    public fun setWindowWanted(wanted: Boolean)

    /** Битрейт видео на лету — так работает ABR. */
    public fun setBitrate(kbps: Int)

    /** Статистика SRT-сокета; null — соединения нет или это RTMP. */
    public fun stats(): BridgeStats?

    /**
     * Прозрачный слой оверлеев (бейдж шагов и т.п.) — запекается в эфир поверх камеры.
     *
     * [pixels] — BGRA с предумноженной альфой, строки по [rowBytes] байт сверху вниз. Память чужая и живёт только до конца
     * вызова: оставить себе — значит скопировать.
     *
     * Картинка размером с нарисованное, а не с кадр: [left] и [top] — её левый верхний угол в
     * пикселях кадра [frameWidth]×[frameHeight]. Размер идёт вместе с картинкой: до первого эфира мост его ещё не знает.
     * null — убрать. Приходит, только когда что-то сменилось, с фонового потока, по одному вызову за раз. Пока играет мем — до
     * двадцати раз в секунду.
     */
    @OptIn(ExperimentalForeignApi::class)
    public fun setOverlay(
        pixels: COpaquePointer?,
        rowBytes: Int,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        frameWidth: Int,
        frameHeight: Int,
    )

    /**
     * Каким боком держат телефон: верхом вправо или влево — так класть кадр, чтобы у зрителя он не был вверх ногами.
     * Зовут с главного потока, на старте и на каждой смене.
     */
    public fun setFrameTop(toRight: Boolean)

    /** Соединение оборвалось само (не через [disconnect]): текст причины или null. */
    public fun setOnDisconnected(listener: (String?) -> Unit)

    /** Камеру пришлось отпустить: приложение свёрнуто без окошка, в эфир идёт только звук. false — вернулась. */
    public fun setOnCameraAway(listener: (Boolean) -> Unit)
}

public data class BridgeCamera(
    val id: String,
    val label: String,
    val isFront: Boolean,
)

public data class BridgeCameraCapabilities(
    val ready: Boolean,
    val minExposureBias: Float,
    val maxExposureBias: Float,
    val lowLightBoost: Boolean,
    val stabilization: Boolean,
)

public data class BridgeVideoConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateKbps: Int,
    /** true — HEVC, false — H.264. */
    val hevc: Boolean,
    /** Интервал опорных кадров, с. */
    val keyFrameIntervalSec: Int,
    val audioBitrateKbps: Int,
)

/**
 * Куда слать. [rtmpUrl] не пустой — Twitch напрямую по RTMP, остальное не используется;
 * иначе SRT на [host]:[port] (при бондинге это 127.0.0.1 — локальный вход srtla-клиента).
 */
public data class BridgeTarget(
    val host: String,
    val port: Int,
    val streamId: String,
    val passphrase: String,
    val latencyMs: Int,
    val rtmpUrl: String,
)

public data class BridgeStats(
    val sendRateKbps: Int,
    val rttMs: Int,
    val pktLossTotal: Int,
    val pktRetransTotal: Int,
    val pktDropTotal: Int,
    val sndBufferMs: Int,
    val bandwidthKbps: Int,
    /** Отправлено без повторов минус то, что ещё в пути. Выброшенное по опозданию не вычитать. */
    val deliveredBytesTotal: Long,
    /**
     * Сколько подтверждений пришло от сервера с начала соединения — `pktRecvACKTotal` из статистики libsrt. По нему
     * общий код замечает, что сервер закрыл соединение, а телефон об этом не узнал. null — мост его не отдаёт, тогда
     * то же самое угадывается по застывшему RTT и полному буферу.
     */
    val acksTotal: Int?,
) {
    // Swift не видит значений по умолчанию: без этого конструктора нынешний мост перестал бы собираться
    public constructor(
        sendRateKbps: Int,
        rttMs: Int,
        pktLossTotal: Int,
        pktRetransTotal: Int,
        pktDropTotal: Int,
        sndBufferMs: Int,
        bandwidthKbps: Int,
        deliveredBytesTotal: Long,
    ) : this(
        sendRateKbps = sendRateKbps,
        rttMs = rttMs,
        pktLossTotal = pktLossTotal,
        pktRetransTotal = pktRetransTotal,
        pktDropTotal = pktDropTotal,
        sndBufferMs = sndBufferMs,
        bandwidthKbps = bandwidthKbps,
        deliveredBytesTotal = deliveredBytesTotal,
        acksTotal = null,
    )
}
