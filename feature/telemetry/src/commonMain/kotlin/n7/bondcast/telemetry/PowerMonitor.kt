package n7.bondcast.telemetry

import kotlinx.coroutines.flow.Flow

internal data class PowerState(val percent: Int, val charging: Boolean)

/** Заряд и зарядка: меняются медленно, поэтому хватает опроса раз в [POWER_POLL_MS]. */
internal fun interface PowerMonitor {
    fun states(): Flow<PowerState>
}

internal const val POWER_POLL_MS = 30_000L
