package n7.bondcast.stream

public data class StreamStats(
    val sendRateKbps: Int,
    val rttMs: Int,
    val pktLossTotal: Int,
    val pktRetransTotal: Int,
    val pktDropTotal: Int,
    val sndBufferMs: Int,
    val bandwidthKbps: Int,
    /**
     * Сколько байт ушло из буфера отправки с начала соединения, без повторов: дошло или выброшено по опозданию.
     * Число для автобитрейта, он рассчитан именно на него. Что сервер получил на самом деле — [confirmedBytesTotal].
     */
    val deliveredBytesTotal: Long,
    /** Отставание видеоэнкодера от реального времени (перегрев/непосильный битрейт), мс. */
    val encoderLagMs: Int,
    /** Сколько подтверждений пришло от сервера с начала соединения; null — платформа их не считает. */
    val acksTotal: Int? = null,
    /**
     * Сколько байт сервер подтвердил вовремя. Дошедшее так поздно, что отправитель его уже выбросил, не считается.
     * По умолчанию — оценка снизу: выброшенное могло и не быть отправлено.
     */
    val confirmedBytesTotal: Long = (deliveredBytesTotal - pktDropTotal * PACKET_BYTES).coerceAtLeast(0L),
)

/** Пакет SRT с TS: 1316 байт данных и 44 — заголовки. */
internal const val PACKET_BYTES: Long = 1_360L
