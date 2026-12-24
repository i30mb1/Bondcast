package n7.bondcast.stream

import kotlin.math.min

/** Значок связи: сколько столбиков горит. Красный — только обрыв, жёлтый — эфир идёт, но с сетями что-то не так. */
public enum class LinkSignal(public val bars: Int) {
    OFF(0),
    BAD(1),
    WARN(2),
    GOOD(3),
}

/**
 * Во время обрыва замеров нет вовсе, и «нет плохих новостей» выглядело бы как полная связь — поэтому сначала фаза.
 *
 * @param reconnecting эфир рвался, и это повторная попытка: без него значок гас бы на каждую попытку, то есть почти половину
 *   обрыва выглядел бы спокойным.
 */
internal fun linkSignal(phase: StreamPhase, trouble: Boolean, reconnecting: Boolean): LinkSignal = when (phase) {
    StreamPhase.Idle -> LinkSignal.OFF
    StreamPhase.Connecting -> if (reconnecting) LinkSignal.BAD else LinkSignal.OFF
    is StreamPhase.Retrying -> LinkSignal.BAD
    is StreamPhase.Live -> if (trouble) LinkSignal.WARN else LinkSignal.GOOD
}

/**
 * Не тянет ли связь эфир. Судит по тому, что видят зрители: данные копятся, выбрасываются или картинку пришлось сильно сжать.
 * Потери и задержка сами по себе не беда — их SRT и бондинг лечат на ходу, а значок от них мигал бы весь эфир.
 */
internal class WeakLink {

    private var bad = 0
    private var calm = 0
    private var weak = false

    /** Раз в секунду. */
    fun update(health: StreamHealth?, bitrateKbps: Int, maxBitrateKbps: Int): Boolean {
        val squeezed = bitrateKbps in 1 until min(SQUEEZED_KBPS, maxBitrateKbps / SQUEEZED)
        val now = health != null && (health.bufLevel != HealthLevel.OK || health.dropLevel != HealthLevel.OK || squeezed)
        if (now) {
            bad++
            calm = 0
        } else {
            calm++
            bad = 0
        }
        if (bad >= BAD_SECONDS) weak = true
        if (calm >= CALM_SECONDS) weak = false
        return weak
    }

    companion object {
        /**
         * Меньше этого мыло видно уже на экране телефона. От потолка не зависит: картинка на 1500 кбит/с не стала хуже оттого, что
         * автоматике разрешили 8000.
         */
        const val SQUEEZED_KBPS = 1_125

        /** Человек сам попросил мало: тогда беда — меньше четверти от его числа. */
        private const val SQUEEZED = 4
        private const val BAD_SECONDS = 3
        private const val CALM_SECONDS = 5
    }
}
