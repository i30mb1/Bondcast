package n7.bondcast.bonding

import kotlinx.coroutines.flow.StateFlow

public interface SrtlaClient {

    /** Живой снимок линков бондинга (пустой, когда бондинг не запущен). */
    val links: StateFlow<List<LinkInfo>>

    suspend fun start(target: SrtlaTarget): Int

    suspend fun stop()
}
