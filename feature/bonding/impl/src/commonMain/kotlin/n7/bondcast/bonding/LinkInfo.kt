package n7.bondcast.bonding

import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport

public data class LinkInfo(
    val id: Int,
    val transport: Transport,
    val reg: RegState,
    /** Отвечает ли линк: зарегистрирован, но зависший — уже нет. */
    val alive: Boolean,
    val sendRateKbps: Int,
    /** Очередь в сети линка, мс. */
    val queueMs: Int,
    val inFlight: Int,
    val window: Int,
    /** В запасе: связь держит, а поток несёт, только когда остальные не справляются. */
    val spare: Boolean = false,
    /** Идёт на домашний адрес сервера, а не на внешний. */
    val home: Boolean = false,
    /** Сколько пакетов не отправили, потому что по этому линку они опоздали бы, а другого не нашлось. */
    val held: Int = 0,
)
