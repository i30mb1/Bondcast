package n7.bondcast.stream

import kotlin.concurrent.Volatile

/**
 * Сколько эфир унёс, когда он идёт одним соединением и сетей по отдельности не видно.
 *
 * Счёт берём у самого соединения, а он с каждым переподключением начинается заново: прежнее прибавляем сами. Итог остаётся до
 * следующего эфира.
 */
internal class ConnectionTraffic {

    private var connection: StreamPhase.Live? = null
    private var before = 0L
    private var now = 0L
    private var last = NONE
    private var stale = NONE

    @Volatile
    var total = 0L
        private set

    /** Раз в секунду. [confirmed] — сколько подтвердил сервер с начала соединения; null — замеров нет. */
    fun update(live: StreamPhase.Live?, confirmed: Long?) {
        if (live != null && live != connection) {
            connection = live
            before = total
            now = 0
            // соединение уже новое, а замер ещё от прежнего: прибавить его второй раз нельзя
            stale = last
        }
        if (live == null || confirmed == null || confirmed == stale) return
        stale = NONE
        last = confirmed
        // счёт подтверждённого бывает и назад: сервер не дождался того, что телефон уже выбросил
        now = maxOf(now, confirmed)
        total = before + now
    }

    fun reset() {
        connection = null
        before = 0
        now = 0
        total = 0
    }

    private companion object {
        const val NONE = -1L
    }
}
