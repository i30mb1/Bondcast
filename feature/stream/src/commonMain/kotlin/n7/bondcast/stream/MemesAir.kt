package n7.bondcast.stream

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import n7.bondcast.memes.AirState

/** @param unseenMs сколько до этой минуты зритель на самом деле уже ничего не получал: обрыв видно не сразу. */
public data class Air(val state: AirState, val unseenMs: Long = 0)

/**
 * Увидит ли зритель мем или донат прямо сейчас.
 *
 * @param cameraAway камеры в эфире нет, идёт только звук.
 */
public fun StreamController.memesAir(cameraAway: Flow<Boolean> = flowOf(false)): Flow<Air> = combine(phase, stats, cameraAway) { phase, stats, away ->
    Air(airState(phase, stillPicture = stats?.stillPicture == true, cameraAway = away), (phase as? StreamPhase.Retrying)?.unseenMs ?: 0)
}.distinctUntilChanged()

internal fun airState(phase: StreamPhase, stillPicture: Boolean, cameraAway: Boolean = false): AirState = when (phase) {
    StreamPhase.Idle -> AirState.OFF
    is StreamPhase.Live -> when {
        // картинка замерла, чтобы дошёл голос: мем в неё не попадёт, а звук займёт место голоса
        stillPicture -> AirState.WAITING
        cameraAway -> AirState.NO_PICTURE
        else -> AirState.LIVE
    }
    StreamPhase.Connecting, is StreamPhase.Retrying -> AirState.WAITING
}
