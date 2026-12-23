package n7.bondcast.steps

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import n7.bondcast.logging.Log
import platform.CoreMotion.CMErrorMotionActivityNotAuthorized
import platform.CoreMotion.CMErrorMotionActivityNotAvailable
import platform.CoreMotion.CMErrorNotAuthorized
import platform.CoreMotion.CMErrorNotAvailable
import platform.CoreMotion.CMPedometer
import platform.CoreMotion.CMPedometerData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSProcessInfo
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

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

    private val _status = MutableStateFlow(if (available) StepsStatus.CHECKING else StepsStatus.NO_SENSOR)
    override val status: StateFlow<StepsStatus> = _status.asStateFlow()

    private var listening = false

    override fun start() {
        if (!available || listening) return
        listening = true
        val sinceBoot = minOf(NSProcessInfo.processInfo.systemUptime, MAX_HISTORY_S)
        val boot = NSDate.dateWithTimeIntervalSinceNow(-sinceBoot)
        // первое число — отдельным запросом: на него система отвечает сразу, а обновления присылает, когда человек пойдёт
        pedometer.queryPedometerDataFromDate(boot, NSDate()) { data, error -> onMain { accept(data, error) } }
        pedometer.startPedometerUpdatesFromDate(boot) { data, error -> onMain { accept(data, error) } }
    }

    private fun accept(data: CMPedometerData?, error: NSError?) {
        if (!listening) return
        val refusal = error?.let(::refusalOf)
        if (error != null) Log.w(TAG, "шагомер ответил ошибкой ${error.code}")
        if (refusal != null) {
            // отписываемся, чтобы следующий start попробовал заново
            stop()
            _status.value = refusal
            return
        }
        data?.numberOfSteps?.intValue?.let { _rawSteps.value = it }
        _status.value = StepsStatus.READY
    }

    /** null — ошибка не про датчик и не про доступ (например, пока нет истории): счёт это не отменяет. */
    private fun refusalOf(error: NSError): StepsStatus? = when (error.code) {
        CMErrorNotAvailable.toLong(), CMErrorMotionActivityNotAvailable.toLong() -> StepsStatus.NO_SENSOR
        CMErrorNotAuthorized.toLong(), CMErrorMotionActivityNotAuthorized.toLong() -> StepsStatus.NO_ACCESS
        else -> null
    }

    private fun onMain(action: () -> Unit) = dispatch_async(dispatch_get_main_queue(), action)

    override fun stop() {
        if (!listening) return
        pedometer.stopPedometerUpdates()
        listening = false
    }

    private companion object {
        const val TAG = "StepsCounter"
        const val MAX_HISTORY_S = 7.0 * 24 * 3600
    }
}
