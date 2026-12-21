package n7.bondcast.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import n7.bondcast.logging.Log
import n7.srtla.abr.ResolutionLadder
import kotlin.concurrent.Volatile

/**
 * Лестница разрешений в эфире: ступень выбирает [ResolutionLadder] по битрейту рядом с автобитрейтом, а меняет кадр платформа,
 * [LiveResizeTract]. Смена идёт в своей корутине, [run]: она ждёт ключевого кадра нового размера, а опрос статистики ждать
 * не может. За раз — одна смена; пока она шла, ступень могла смениться снова — тогда следом идёт последняя.
 *
 * Смена не вышла (второй кодер не поднялся или не дал ключевого кадра) — через [RETRY_AFTER_MS] пробуем ту ступень, что хочется
 * тогда: решатель уже на новой ступени и сам её больше не попросит, а без повтора кадр остался бы 720p и на хорошей сети. Не вышла
 * дважды подряд на одном соединении — до конца сеанса кадр больше не уменьшаем: на телефоне, где второй кодер не открывается,
 * каждая попытка стоила бы зрителю паузы. Перед этим один раз возвращаем полный кадр — штатному кодеру второй не нужен, — чтобы
 * не застрять в малом. Неудачи прошлого соединения не в счёт: смену мог оборвать и разрыв, о котором контроллер узнал позже.
 *
 * @param full кадр из настроек: с него начинается каждое соединение
 * @param tract чем менять кадр; спрашивать каждый раз: пайплайн собирается заново. null — платформа не умеет (iOS со старым
 * мостом, прямой RTMP), и лестница тогда молчит
 */
internal class VideoLadder(
    private val full: VideoSize,
    private val ladder: ResolutionLadder,
    private val observer: StreamObserver,
    private val tract: () -> LiveResizeTract?,
) {
    /** Какую высоту хочется на соединении [Want.connection]. */
    private data class Want(val connection: Int, val height: Int)

    private val wanted = MutableStateFlow(Want(0, full.short))

    @Volatile
    private var broken = false

    /** Новое соединение: движок начинает его с полного кадра, лестница — с начала. Зовёт тот же, кто зовёт [onSample]. */
    fun onConnected() {
        ladder.reset()
        wanted.value = Want(wanted.value.connection + 1, full.short)
    }

    /**
     * Замер автобитрейта, пять раз в секунду. @param adapts false — автобитрейт выключен или подстраиваться не по чему: кадр
     * полный.
     */
    fun onSample(nowNanos: Long, targetKbps: Int, queueMs: Int, adapts: Boolean) {
        if (broken || tract() == null) return
        val height = if (adapts) {
            ladder.onSample(nowNanos, targetKbps, queueMs)
        } else {
            ladder.reset()
            full.short
        }
        wanted.value = wanted.value.copy(height = height)
    }

    /** Доводит выбранную высоту до движка, пока сеанс идёт. */
    suspend fun run() {
        var connection = -1
        var applied = full
        var failures = 0
        wanted.collect { want ->
            if (want.connection != connection) {
                connection = want.connection
                applied = full
                failures = 0
            }
            var height = want.height
            while (!broken && height != applied.short) {
                val got = attempt(height)
                // пока менялся кадр, соединение сменилось: движок уже начал новое с полного кадра
                if (wanted.value.connection != connection) return@collect
                if (got != null) {
                    failures = 0
                    observer.onVideoSize(applied, got, if (got.short < applied.short) "down" else "up")
                    applied = got
                    return@collect
                }
                broken = ++failures >= GIVE_UP_AFTER
                Log.w(TAG, "кадр $applied → ${height}p не сменился${if (broken) ", до конца эфира не уменьшаем" else ", повторим"}")
                observer.onVideoSize(applied, applied, "failed")
                if (broken) {
                    if (applied != full) applied = back(applied)
                    return@collect
                }
                delay(RETRY_AFTER_MS)
                if (wanted.value.connection != connection) return@collect
                height = wanted.value.height
            }
        }
    }

    /** Лестница сдалась в малом кадре: один раз вернуть полный. @return кадр, что теперь в эфире. */
    private suspend fun back(applied: VideoSize): VideoSize {
        val got = attempt(full.short) ?: return applied
        observer.onVideoSize(applied, got, "up")
        return got
    }

    /** @return кадр, что теперь в эфире; null — смена не вышла или менять нечем. */
    private suspend fun attempt(height: Int): VideoSize? {
        val resize = tract() ?: return null
        return try {
            resize.resize(height)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Log.w(TAG, "смена кадра упала: $e")
            null
        }
    }

    private companion object {
        const val TAG = "StreamSession"
        const val GIVE_UP_AFTER = 2

        /** Через сколько повторить смену, что не вышла: пауза у зрителя на неудаче до 1,5 с, чаще не стоит. */
        const val RETRY_AFTER_MS = 5_000L
    }
}
