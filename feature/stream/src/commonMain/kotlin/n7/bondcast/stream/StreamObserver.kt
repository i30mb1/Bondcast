package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import n7.bondcast.settings.StreamSettings

/**
 * Кто смотрит за эфиром со стороны, например записывает данные о нём. Куда они уходят, контроллер
 * не знает.
 *
 * Зовут прямо из опроса статистики и из разных потоков, поэтому ждать и долго работать здесь нельзя.
 */
public interface StreamObserver {

    /** Сеанс начался: всё дальнейшее, включая переподключения, — он, пока не придёт [onSessionEnd]. */
    public fun onSessionStart(settings: StreamSettings)

    public fun onPhase(phase: StreamPhase)

    /** Раз в секунду весь сеанс, в том числе пока соединения нет. */
    public fun onSecond(second: StreamSecond)

    /** Линки бондинга изменились; зовётся до пяти раз в секунду. */
    public fun onLinks(links: List<LinkInfo>)

    /** Кодеру задали другой битрейт. */
    public fun onBitrate(fromKbps: Int, toKbps: Int, reason: String)

    /** Стример сдвинул пределы посреди эфира. */
    public fun onLimits(limits: StreamLimits)

    /**
     * Лестница разрешений сменила кадр посреди эфира ([reason] — `down`, `up`) или не смогла (`failed`, тогда [to] равно
     * [from]; после второй неудачи подряд кадр до конца сеанса больше не меняется). На новом соединении кадр снова полный,
     * события об этом нет.
     */
    public fun onVideoSize(from: VideoSize, to: VideoSize, reason: String): Unit = Unit

    public fun onSessionEnd()

    /** Никто не смотрит. */
    public object None : StreamObserver {
        override fun onSessionStart(settings: StreamSettings): Unit = Unit
        override fun onPhase(phase: StreamPhase): Unit = Unit
        override fun onSecond(second: StreamSecond): Unit = Unit
        override fun onLinks(links: List<LinkInfo>): Unit = Unit
        override fun onBitrate(fromKbps: Int, toKbps: Int, reason: String): Unit = Unit
        override fun onLimits(limits: StreamLimits): Unit = Unit
        override fun onSessionEnd(): Unit = Unit
    }
}

public data class StreamLimits(val maxKbps: Int, val minKbps: Int, val latencyMs: Int, val abrEnabled: Boolean)

/** Секунда эфира. Между публикациями пять замеров: скачок длиной в один из них виден только в максимумах. */
public data class StreamSecond(
    /** Последний замер, скорость отправки — средняя за секунду; null — соединения или статистики нет. */
    val stats: StreamStats?,
    val rttMaxMs: Int,
    val sndBufferMaxMs: Int,
    /** Очередь линков, см. [n7.srtla.abr.LinksSignal]. */
    val linkQueueMs: Int,
    val linkQueueMaxMs: Int,
    /** Битрейт, заданный кодеру; 0 — эфира сейчас нет. */
    val bitrateKbps: Int,
    val links: List<LinkInfo>,
    /** Сколько процентов секунды картинка стояла, чтобы дошёл голос. */
    val stillPercent: Int = 0,
)
