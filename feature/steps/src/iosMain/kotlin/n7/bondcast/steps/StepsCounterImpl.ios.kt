package n7.bondcast.steps

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.CoreMotion.CMPedometer
import platform.Foundation.NSDate
import platform.Foundation.NSProcessInfo
import platform.Foundation.dateWithTimeIntervalSinceNow

public fun stepsCounter(): StepsCounter = StepsCounterWithLogging(StepsCounterImpl())

/**
 * Шагомер iOS. Сырое число — шаги с загрузки телефона, как у `TYPE_STEP_COUNTER` на Android:
 * тогда база обнуления из настроек значит одно и то же на обеих платформах. iOS хранит шаги
 * за 7 дней — если телефон не перезагружали дольше, счёт идёт от недельной давности.
 */
private class StepsCounterImpl : StepsCounter {

    private val pedometer = CMPedometer()
    private val _rawSteps = MutableStateFlow(0)
    override val rawSteps: StateFlow<Int> = _rawSteps.asStateFlow()
    override val available: Boolean = CMPedometer.isStepCountingAvailable()
    private var listening = false

    override fun start() {
        if (!available || listening) return
        listening = true
        val sinceBoot = minOf(NSProcessInfo.processInfo.systemUptime, MAX_HISTORY_S)
        pedometer.startPedometerUpdatesFromDate(NSDate.dateWithTimeIntervalSinceNow(-sinceBoot)) { data, _ ->
            val steps = data?.numberOfSteps?.intValue ?: return@startPedometerUpdatesFromDate
            _rawSteps.value = steps
        }
    }

    override fun stop() {
        if (!listening) return
        pedometer.stopPedometerUpdates()
        listening = false
    }

    private companion object {
        const val MAX_HISTORY_S = 7.0 * 24 * 3600
    }
}
