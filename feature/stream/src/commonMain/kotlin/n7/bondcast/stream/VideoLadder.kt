package n7.bondcast.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import n7.bondcast.logging.Log
import n7.srtla.abr.ResolutionLadder
import kotlin.concurrent.Volatile

/**
 * Лестница разрешений в эфире: ступень выбирает [ResolutionLadder] по битрейту рядом с автобитрейтом, а меняет кадр платформа,
 * [LiveResizeTract]. Смена идёт в своей корутине, [run]: она ждёт ключевого кадра нового размера, а опрос статистики ждать
 * не может. За раз — одна смена; пока она шла, ступень могла смениться снова — тогда следом идёт последняя.
 *
 * Смена не вышла (второй кодер не поднялся или не дал ключевого кадра) дважды подряд — до конца сеанса кадр больше не трогаем: на
 * телефоне, где второй кодер не открывается, каждая попытка стоила бы зрителю паузы. Одна неудача прощается: смену мог оборвать
 * и разрыв соединения, а о нём контроллер узнаёт позже.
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

    private val wanted = MutableStateFlow(Want(0, full.height))

    @Volatile
    private var broken = false
    private var failures = 0

    /** Новое соединение: движок начинает его с полного кадра, лестница — с начала. Зовёт тот же, кто зовёт [onSample]. */
    fun onConnected() {
        ladder.reset()
        wanted.value = Want(wanted.value.connection + 1, full.height)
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
            full.height
        }
        wanted.value = wanted.value.copy(height = height)
    }

    /** Доводит выбранную высоту до движка, пока сеанс идёт. */
    suspend fun run() {
        var connection = -1
        var applied = full
        wanted.collect { want ->
            if (want.connection != connection) {
                connection = want.connection
                applied = full
            }
            if (broken || want.height == applied.height) return@collect
            val resize = tract() ?: return@collect
            val got = try {
                resize.resize(want.height)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (e: Exception) {
                Log.w(TAG, "смена кадра упала: $e")
                null
            }
            // пока менялся кадр, соединение сменилось: движок уже начал новое с полного кадра
            if (wanted.value.connection != connection) return@collect
            if (got == null) {
                broken = ++failures >= GIVE_UP_AFTER
                Log.w(TAG, "кадр $applied → ${want.height}p не сменился${if (broken) ", до конца эфира не трогаем" else ""}")
                observer.onVideoSize(applied, applied, "failed")
                return@collect
            }
            failures = 0
            observer.onVideoSize(applied, got, if (got.height < applied.height) "down" else "up")
            applied = got
        }
    }

    private companion object {
        const val TAG = "StreamSession"
        const val GIVE_UP_AFTER = 2
    }
}
