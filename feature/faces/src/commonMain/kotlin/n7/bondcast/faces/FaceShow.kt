package n7.bondcast.faces

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** За отведённое время в кадре не нашлось ни одного лица. */
public class NoFaceException : Exception("в кадре нет лица")

/** Эффект здесь не нарисовать: видеочип не умеет нужного или не успел собраться. */
public class NoEffectException(message: String = "этот телефон эффект не нарисует") : Exception(message)

/** Вид эффекта, нарисованного шейдером. */
public enum class FaceLook { VOMIT, RAINBOW }

/**
 * Один показ эффекта шейдером: [play] ждёт в корутине, остальное сообщает поток, который рисует.
 *
 * @param isLight вид попроще: телефон не успевает или перегрет
 */
internal class FaceShow(val look: FaceLook, val target: FaceTarget, val isLight: Boolean) {

    private val prepared = CompletableDeferred<Unit>()
    private val found = CompletableDeferred<Unit>()
    private val done = CompletableDeferred<Unit>()

    /** Время кадра, с которого пошёл эффект; 0 — ещё не пошёл. Трогает только поток рисования. */
    var startedNs = 0L
        private set

    val isOver: Boolean get() = done.isCompleted

    /** До конца показа. Лицо ищем отдельным сроком: первая сборка шейдеров иначе съела бы его, и вышло бы, что лица нет. */
    suspend fun play(onStarted: () -> Unit) {
        withTimeoutOrNull(PREPARE) { prepared.await() } ?: throw NoEffectException("эффект не успел собраться")
        withTimeoutOrNull(SEARCH) { found.await() } ?: throw NoFaceException()
        onStarted()
        done.await()
    }

    fun prepared() {
        prepared.complete(Unit)
    }

    fun started(timeNs: Long) {
        startedNs = timeNs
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
    }
}
