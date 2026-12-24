package n7.bondcast.telemetry

import kotlinx.coroutines.flow.Flow

/** Поколение сотовой сети, через которую идут данные; null — телефон не говорит. */
internal fun interface CellularMonitor {
    fun generations(): Flow<CellularGeneration?>
}

/** @param code как пишем в файл эфира. */
internal enum class CellularGeneration(val code: String) { G2("2G"), G3("3G"), G4("4G"), G5("5G") }

/** Сеть меняется на ходу за секунды, а спросить о ней ничего не стоит. */
internal const val CELLULAR_POLL_MS = 1_000L
