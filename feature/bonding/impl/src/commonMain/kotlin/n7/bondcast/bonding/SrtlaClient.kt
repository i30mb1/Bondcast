package n7.bondcast.bonding

import kotlinx.coroutines.flow.StateFlow

public interface SrtlaClient {

    /** Живой снимок линков бондинга (пустой, когда бондинг не запущен). */
    val links: StateFlow<List<LinkInfo>>

    /** Сколько унесла каждая сеть. Переживает [stop] и новый [start], обнуляет его хозяин эфира. */
    val traffic: SessionTraffic

    suspend fun start(target: SrtlaTarget): Int

    /**
     * Новый вход для следующего SRT-соединения; прежний закрывается. null — платформа этого не умеет, вход остаётся
     * прежним: 127.0.0.1 и порт из [start].
     *
     * libsrt помнит RTT по IP собеседника, и без нового адреса свежее соединение начинало бы с RTT оборвавшегося.
     */
    suspend fun newEntrance(): SrtlaEntrance? = null

    suspend fun stop()
}
