package n7.bondcast.stream

/**
 * Сколько байт сервер правда подтвердил с начала соединения.
 *
 * SRT подтверждает за сервер и то, что сам выбросил по опозданию, поэтому на оборванной сети счётчик
 * доставленного растёт без единого дошедшего пакета — выброшенное вычитаем.
 */
internal val StreamStats.arrivedBytes: Long
    get() = (deliveredBytesTotal - pktDropTotal * PACKET_BYTES).coerceAtLeast(0L)

/** Пакет SRT с TS: 1316 байт данных и 44 — заголовки. */
internal const val PACKET_BYTES = 1_360L
