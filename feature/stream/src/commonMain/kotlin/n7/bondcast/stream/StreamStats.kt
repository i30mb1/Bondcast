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
     * Сколько байт ушло и подтверждено с начала соединения, без повторов. Выброшенное по опозданию SRT тоже числит
     * подтверждённым; что дошло на самом деле — [arrivedBytes].
     */
    val deliveredBytesTotal: Long,
    /** Отставание видеоэнкодера от реального времени (перегрев/непосильный битрейт), мс. */
    val encoderLagMs: Int,
)
