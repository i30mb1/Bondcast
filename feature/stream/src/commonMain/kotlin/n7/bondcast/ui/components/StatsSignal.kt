package n7.bondcast.ui.components

import n7.bondcast.stream.HealthLevel
import n7.bondcast.stream.StreamPhase

/** Что показывает значок связи: сколько столбиков горит и просит ли он внимания. */
internal enum class StatsSignal(val bars: Int, val attention: AttentionLevel) {
    OFF(0, AttentionLevel.NONE),
    BAD(1, AttentionLevel.BAD),
    WARN(2, AttentionLevel.WARN),
    GOOD(3, AttentionLevel.NONE),
}

/**
 * Значок судит не только по замерам, но и по фазе: во время обрыва замеров нет вовсе, и «нет плохих
 * новостей» выглядело бы как полная связь — стример, который смотрит только на кнопки, обрыв бы пропустил.
 */
internal fun statsSignal(phase: StreamPhase, health: HealthLevel?): StatsSignal = when (phase) {
    StreamPhase.Idle, StreamPhase.Connecting -> StatsSignal.OFF
    is StreamPhase.Retrying -> StatsSignal.BAD
    is StreamPhase.Live -> when (health) {
        HealthLevel.BAD -> StatsSignal.BAD
        HealthLevel.WARN -> StatsSignal.WARN
        HealthLevel.OK, null -> StatsSignal.GOOD
    }
}
