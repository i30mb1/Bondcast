package n7.bondcast.stream

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import n7.bondcast.memes.AirState

/**
 * Увидит ли зритель мем прямо сейчас.
 *
 * @param cameraAway камеры в эфире нет, идёт только звук.
 */
internal fun StreamController.memesAir(cameraAway: Flow<Boolean>): Flow<AirState> = combine(phase, stats, cameraAway) { phase, stats, away ->
    airState(phase, stillPicture = stats?.stillPicture == true, cameraAway = away)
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
