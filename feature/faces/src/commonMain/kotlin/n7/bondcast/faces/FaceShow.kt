package n7.bondcast.faces

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.logging.Log
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** За отведённое время в кадре не нашлось ни одного лица. */
public class NoFaceException : Exception("в кадре нет лица")

/** Эффект здесь не нарисовать: видеочип не умеет нужного или не успел собраться. */
public class NoEffectException(message: String = "этот телефон эффект не нарисует") : Exception(message)

/** Что собрать. */
internal data class ArtVariant(val look: FaceLook, val isLight: Boolean)

/**
 * Один показ эффекта шейдером: [play] ждёт в корутине, остальное сообщает поток, который рисует.
 *
 * @param isLight вид попроще: телефон не успевает или перегрет
 */
internal class FaceShow(val look: FaceLook, val target: FaceTarget, val isLight: Boolean) {

    val variant = ArtVariant(look, isLight)

    private val prepared = CompletableDeferred<Unit>()
    private val found = CompletableDeferred<Unit>()
    private val done = CompletableDeferred<Unit>()

    /** Время кадра, с которого пошёл эффект; 0 — ещё не пошёл. Трогает только поток рисования. */
    var startedNs = 0L
        private set

    private var lengthNs = 0L

    /** Сколько кадров пришло. Пишет только поток рисования. */
    @Volatile
    private var frames = 0

    val isOver: Boolean get() = done.isCompleted

    /** До конца показа. Лицо ищем отдельным сроком: первая сборка шейдеров иначе съела бы его, и вышло бы, что лица нет. */
    suspend fun play(onStarted: () -> Unit) {
        val from = TimeSource.Monotonic.markNow()
        withTimeoutOrNull(PREPARE) { prepared.await() } ?: throw NoEffectException("эффект не успел собраться")
        val ready = from.elapsedNow()
        withTimeoutOrNull(SEARCH) { found.await() } ?: throw NoFaceException()
        Log.i("FaceShader", "эффект собран за ${ready.inWholeMilliseconds} мс, лицо через ${from.elapsedNow().inWholeMilliseconds} мс")
        onStarted()
        // конец показа отмеряют кадры; сменили камеру или свернули приложение — кончать его некому, и следующий мем ждал бы зря
        withTimeoutOrNull(lengthNs.nanoseconds) { done.await() }
        while (!isOver) {
            val before = frames
            withTimeoutOrNull(SPARE) { done.await() }
            if (isOver || frames != before) continue
            Log.w("FaceShader", "кадры перестали приходить, показ кончаем")
            finish()
        }
    }

    /** Пришёл кадр камеры. */
    fun seen() {
        frames++
    }

    fun prepared() {
        prepared.complete(Unit)
    }

    /** Лицо нашлось, рисуем первый кадр. */
    fun started(timeNs: Long, lengthNs: Long) {
        startedNs = timeNs
        this.lengthNs = lengthNs
    }

    /** Кадр с эффектом готов. До первого такого показ не начат: сорвётся — зритель ничего не видел, баллы вернутся. */
    fun shown() {
        found.complete(Unit)
    }

    fun finish() {
        done.complete(Unit)
    }

    /** Уже шёл — просто кончится раньше. */
    fun fail(): Unit = stop(NoEffectException())

    /** На его место встал следующий. */
    fun replace(): Unit = stop(NoFaceException())

    private fun stop(why: Exception) {
        prepared.completeExceptionally(why)
        found.completeExceptionally(why)
        done.complete(Unit)
    }

    companion object {
        /** Первый показ собирает шейдеры по частям, а в темноте камера даёт 15 к/с. */
        val PREPARE = 4.seconds
        val SEARCH = 2.seconds

        /** На сколько показ бывает длиннее эффекта: придержанные кадры отпускаем и на 10 к/с. Дольше без кадров не ждём. */
        val SPARE = 1.seconds
    }
}
