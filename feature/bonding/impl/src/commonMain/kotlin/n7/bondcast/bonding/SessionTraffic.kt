package n7.bondcast.bonding

import n7.srtla.scheduler.Transport
import kotlin.concurrent.Volatile

/**
 * Сколько байт ушло через каждую сеть за эфир.
 *
 * Считают сами линки на удачной отправке, одним сложением: таймеров и записи на диск тут нет. Счётчик один на вид сети и
 * переживает линки, поэтому переподключение, новый сокет и переезд на домашний адрес итог не обнуляют. После эфира итог
 * остаётся до следующего.
 */
public class SessionTraffic {

    private val counters = Transport.entries.map { Counter() }

    /** Куда складывать отправленное через [transport]. Писать только из io-потока бондинга. */
    public fun counter(transport: Transport): Counter = counters[transport.ordinal]

    /** Новый эфир — с нуля. Запоминаем начало, а не стираем: io-поток мог бы дописать поверх нуля прежнюю сумму. */
    public fun reset() {
        for (counter in counters) counter.start = counter.bytes
    }

    /** Только сети, которые что-то унесли. */
    public fun snapshot(): Map<Transport, Long> = buildMap {
        for (transport in Transport.entries) {
            val counter = counters[transport.ordinal]
            val sent = counter.bytes - counter.start
            if (sent > 0) put(transport, sent)
        }
    }

    public class Counter internal constructor() {
        @Volatile
        internal var bytes: Long = 0

        @Volatile
        internal var start: Long = 0

        public fun add(sent: Int) {
            bytes += sent
        }
    }
}
