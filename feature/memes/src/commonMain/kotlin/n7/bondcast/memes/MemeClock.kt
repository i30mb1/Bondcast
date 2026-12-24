package n7.bondcast.memes

import kotlinx.coroutines.CompletableDeferred
import kotlin.concurrent.Volatile

/** Монотонные часы. Не лямбда `() -> Long`: та заворачивает число в объект на каждом кадре камеры. */
internal fun interface NanoTime {
    fun now(): Long
}

/** Часы одного мема. Со звуком их ведёт звук, без звука — монотонные часы. До [start] мем стоит на первом кадре. */
internal class MemeClock(private val time: NanoTime) {

    private val started = CompletableDeferred<Unit>()

    @Volatile
    private var zero = 0L

    @Volatile
    var isRunning = false
        private set

    /** Мем начался в [at]. Повторный вызов поправляет часы: звук сообщает о себе всё точнее. */
    fun start(at: Long) {
        zero = at
        isRunning = true
        started.complete(Unit)
    }

    suspend fun awaitStart() = started.await()

    /** Когда начался мем; до [start] смысла не имеет. */
    val startedAt: Long get() = zero

    fun positionMs(): Long = if (isRunning) ((time.now() - zero) / 1_000_000).coerceAtLeast(0) else 0
}
