package n7.bondcast.ios

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.stream.LiveResizeTract
import n7.bondcast.stream.VideoSize
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

/**
 * Смена размера кадра посреди эфира для лестницы разрешений, см. [LiveResizeTract].
 *
 * Отдельно от [MediaBridge], как и [BridgeVoiceFirst]: мост может этого и не уметь — тогда лестница на iOS выключена, кадр весь
 * эфир из настроек. При прямом RTMP мост сразу отвечает, что смена не вышла: лестницы там нет и на Android.
 *
 * Что требуется от моста: соединение SRT, звук и номер дорожки MPEG-TS остаются прежними; первый кадр нового размера —
 * ключевой (IDR) с новым описанием потока (SPS/PPS, у HEVC ещё VPS); битрейт — тот же, что был.
 */
public interface BridgeLiveResize {

    /**
     * Перейти на кадр [width]×[height]; полный кадр из настроек — обратно к нему. [done] — когда первый ключевой кадр нового
     * размера ушёл в упаковку (true) или смена не вышла и идёт прежний (false). Зовётся с фонового потока, по одной смене за раз.
     * Камера кадров не даёт (приложение свёрнуто) — тоже true: ждать нечего, первый же кадр выйдет нового размера.
     * [done] обязан прийти и тогда, когда эфир оборвался посреди смены. Не пришёл за [BridgeLiveResizeTract.RESIZE_WAIT_MS] — смена считается не
     * вышедшей, поздний ответ отбрасывается.
     */
    public fun resizeVideo(width: Int, height: Int, done: (Boolean) -> Unit)
}

/** @param full кадр из настроек, от него считается уменьшенный той же формы */
internal class BridgeLiveResizeTract(
    private val bridge: BridgeLiveResize,
    private val full: () -> VideoSize?,
    private val waitMs: Long = RESIZE_WAIT_MS,
) : LiveResizeTract {

    /** Кадр, который мост отдаёт сейчас; null — тот, что в настройках. */
    @Volatile
    var current: VideoSize? = null
        private set

    override suspend fun resize(height: Int): VideoSize? {
        val size = scaled(full() ?: return null, height)
        // мост мог не ответить вовсе (эфир оборвался посреди смены): без предела лестница ждала бы до конца сеанса
        val ok = withTimeoutOrNull(waitMs) {
            suspendCancellableCoroutine { cont -> bridge.resizeVideo(size.width, size.height) { if (cont.isActive) cont.resume(it) } }
        }
        if (ok != true) return null
        current = size
        return size
    }

    /** Мост настроен заново из настроек: кадр снова полный. */
    fun onConfigured() {
        current = null
    }

    internal companion object {
        /** На Android свой кодер ждём 1,5 с; мосту — с запасом на пересоздание VTCompressionSession. */
        const val RESIZE_WAIT_MS = 2_500L

        /** Той же формы, стороны чётные: VideoToolbox нечётных не кодирует. Полный и больше — полный. */
        fun scaled(full: VideoSize, height: Int): VideoSize {
            val short = minOf(full.width, full.height)
            if (height >= short) return full
            fun even(side: Int) = maxOf(2, (side.toLong() * height / short).toInt() / 2 * 2)
            return VideoSize(even(full.width), even(full.height))
        }
    }
}
