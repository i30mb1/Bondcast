package n7.bondcast.thermal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn

/**
 * Один опрос нагрева на всех. Датчик смотрят и экран, и запись данных об эфире, а Android на два
 * запроса `getThermalHeadroom` подряд отвечает на второй NaN — шкала на экране прыгала бы.
 */
internal class ThermalMonitorShared(origin: ThermalMonitor) : ThermalMonitor {

    private val shared = origin.states().shareIn(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
        replay = 1,
    )

    override fun states(): Flow<ThermalState> = shared
}
