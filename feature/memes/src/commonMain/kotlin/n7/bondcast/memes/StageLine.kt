package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Чем кончилось выступление. */
public sealed interface TurnEnd {
    public data object Done : TurnEnd

    /** Оборвано: пропустили, нажали «Стоп» или кончился эфир. */
    public data object Stopped : TurnEnd

    /** Так и не закончило само. */
    public data object Hung : TurnEnd
    public data class Failed(val why: Throwable?) : TurnEnd
}

/** То, что играет в эфире: один мем или один донат. */
public interface StageTurn {
    /** Сколько продлится всё вместе, насколько это известно сейчас: по ходу [play] может и вырасти, и сократиться. */
    public val durationMs: Long

    /** Очередь дошла. Зовётся раньше [play]. */
    public fun started()

    /** Играет до конца; отмена обрывает. */
    public suspend fun play()

    /** Ровно один раз после [started]. */
    public fun ended(end: TurnEnd)
}

/** Кто ставит в общую очередь. Свои ждущие и правила, кого из них играть, у каждого свои. */
public interface StageSource {
    /** Следующий, кого можно играть прямо сейчас; null — никого. Отданный уже не ждёт. */
    public fun take(): StageTurn?

    /** Очередь сдвинулась: самое время подготовить следующего. */
    public fun moved(): Unit = Unit

    /** «Стоп» всем: ждущих больше нет. */
    public fun clear()

    /**
     * Эфир сменился, новый уже в [StageLine.air]. Начинать следующего отсюда нельзя: очередь позовёт [take], когда узнают все.
     *
     * @param unseenMs сколько до этой минуты зритель на самом деле уже ничего не получал: обрыв видно не сразу.
     */
    public fun airChanged(previous: AirState, unseenMs: Long): Unit = Unit
}

/**
 * Одна очередь на всех, кто звучит в эфире: играют по одному, с паузой. Зовут из одного потока — того же, на котором работает
 * [scope]; дети [scope] не должны ронять друг друга (SupervisorJob).
 */
public class StageLine(internal val scope: CoroutineScope) {

    private class OnStage(val source: StageSource) {
        var isSkipped = false
    }

    private val sources = ArrayList<StageSource>()

    /** Играющий вместе с паузой после него. */
    private var busy: Job? = null
    private var sounding: Job? = null
    private var onStage: OnStage? = null

    /** Что сейчас с эфиром — одно на всех, иначе один начал бы играть в эфире, о конце которого другой уже знает. */
    public var air: AirState = AirState.OFF
        private set

    /** @param unseenMs см. [StageSource.airChanged]. */
    public fun air(state: AirState, unseenMs: Long = 0) {
        if (state == air && unseenMs == 0L) return
        val previous = air
        air = state
        sources.forEach { it.airChanged(previous, unseenMs) }
        next()
    }

    /** @param isFirst вперёд всех, кто уже встал. */
    public fun join(source: StageSource, isFirst: Boolean = false) {
        if (isFirst) sources.add(0, source) else sources += source
    }

    /** У кого-то из [StageSource] появилось что играть. */
    public fun next() {
        if (busy == null) {
            for (source in sources) {
                start(source, source.take() ?: continue)
                break
            }
        }
        sources.forEach { it.moved() }
    }

    /** Оборвать играющего, если он от [source]. Остальные сыграют дальше. */
    public fun skip(source: StageSource) {
        val now = onStage?.takeIf { it.source === source } ?: return
        now.isSkipped = true
        sounding?.cancel()
    }

    /** Замолчать сейчас же, если играет [source]. Пауза не нужна: после этого зовут [next]. */
    public fun stop(source: StageSource) {
        if (onStage?.source === source) silence()
    }

    /** «Стоп» всем. */
    public fun stop() {
        // играющий первым: иначе следующий начался бы раньше, чем этот замолчал
        silence()
        sources.forEach { it.clear() }
        next()
    }

    private fun silence() {
        sounding?.cancel()
        busy?.cancel()
        busy = null
        onStage = null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun start(source: StageSource, turn: StageTurn) {
        val now = OnStage(source)
        onStage = now
        turn.started()
        // сразу, не дожидаясь очереди диспетчера: «Стоп» до первого шага оставил бы начатое незакрытым
        busy = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // отдельно от этой корутины: завис — бросаем и идём дальше, а не ждём, пока отвиснет
            val work = scope.async { turn.play() }
            sounding = work
            var end: TurnEnd = TurnEnd.Stopped
            try {
                val isOver = work.endsInTime(turn)
                val broken = if (isOver) work.getCompletionExceptionOrNull() else null
                end = when {
                    isOver && broken == null -> TurnEnd.Done
                    now.isSkipped -> TurnEnd.Stopped
                    isOver -> TurnEnd.Failed(broken)
                    else -> TurnEnd.Hung
                }
            } finally {
                work.cancel()
                turn.ended(end)
            }
            delay(PAUSE)
            busy = null
            next()
        }
    }

    /** false — завис. Пока ждали, срок мог вырасти: тогда ждём и остаток. */
    private suspend fun Job.endsInTime(turn: StageTurn): Boolean {
        var waited = Duration.ZERO
        while (true) {
            val left = turn.durationMs.milliseconds + HANG_AFTER - waited
            if (!left.isPositive()) return false
            if (withTimeoutOrNull(left) { join() } != null) return true
            waited += left
        }
    }

    private companion object {
        val HANG_AFTER = 3.seconds
        val PAUSE = 300.milliseconds
    }
}
