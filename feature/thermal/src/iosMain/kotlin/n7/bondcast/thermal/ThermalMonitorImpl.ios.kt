package n7.bondcast.thermal

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSProcessInfoThermalState
import platform.Foundation.NSProcessInfoThermalStateDidChangeNotification
import platform.Foundation.thermalState

public fun thermalMonitor(log: (String) -> Unit = {}): ThermalMonitor =
    ThermalMonitorShared(ThermalMonitorWithLogging(ThermalMonitorImpl(), log))

/**
 * Нагрев на iOS: только четыре уровня `thermalState`. Запаса до троттлинга (headroom) и
 * температуры батареи система приложению не даёт — шкала нагрева строится по уровню.
 */
private class ThermalMonitorImpl : ThermalMonitor {

    override fun states(): Flow<ThermalState> = callbackFlow {
        fun push() {
            trySend(ThermalState(status(NSProcessInfo.processInfo.thermalState), headroom = null, batteryTempC = null))
        }
        // Читаем уровень до подписки — таково требование системы: «you must access the
        // thermalState property prior to registering for the notification» (NSProcessInfo.h).
        // Иначе уведомления о нагреве могут не приходить, и автоматика охлаждения не сработает.
        push()
        val observer = NSNotificationCenter.defaultCenter.addObserverForName(
            NSProcessInfoThermalStateDidChangeNotification,
            null,
            NSOperationQueue.mainQueue,
        ) { _ -> push() }
        awaitClose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
    }

    private fun status(state: NSProcessInfoThermalState): Int = when (state) {
        NSProcessInfoThermalState.NSProcessInfoThermalStateNominal -> ThermalStatus.NONE
        NSProcessInfoThermalState.NSProcessInfoThermalStateFair -> ThermalStatus.LIGHT
        NSProcessInfoThermalState.NSProcessInfoThermalStateSerious -> ThermalStatus.SEVERE
        NSProcessInfoThermalState.NSProcessInfoThermalStateCritical -> ThermalStatus.CRITICAL
        else -> ThermalStatus.NONE
    }
}
