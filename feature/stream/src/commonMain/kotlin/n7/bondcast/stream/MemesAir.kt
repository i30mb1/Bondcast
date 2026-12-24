package n7.bondcast.stream

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import n7.bondcast.memes.AirState

/** Увидит ли зритель мем прямо сейчас. */
public val StreamController.memesAir: Flow<AirState>
    get() = combine(phase, stats) { phase, stats -> airState(phase, stillPicture = stats?.stillPicture == true) }.distinctUntilChanged()

internal fun airState(phase: StreamPhase, stillPicture: Boolean): AirState = when (phase) {
    StreamPhase.Idle -> AirState.OFF
    // картинка замерла, чтобы дошёл голос: мем в неё не попадёт, а звук займёт место голоса
    is StreamPhase.Live -> if (stillPicture) AirState.WAITING else AirState.LIVE
    StreamPhase.Connecting, is StreamPhase.Retrying -> AirState.WAITING
}
