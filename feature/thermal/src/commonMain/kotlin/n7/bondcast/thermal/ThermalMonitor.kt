package n7.bondcast.thermal

import kotlinx.coroutines.flow.Flow

public interface ThermalMonitor {
    fun states(): Flow<ThermalState>
}
