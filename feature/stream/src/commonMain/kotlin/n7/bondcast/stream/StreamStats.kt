package n7.bondcast.stream

public data class StreamStats(
    val sendRateKbps: Int,
    val rttMs: Int,
    val pktLossTotal: Int,
    val pktRetransTotal: Int,
    val pktDropTotal: Int,
    val sndBufferMs: Int,
    val bandwidthKbps: Int,
    /** Сколько байт сервер подтвердил с начала соединения. Дошедшее так поздно, что отправитель его уже выбросил, не считается. */
    val confirmedBytesTotal: Long,
    /** Отставание видеоэнкодера от реального времени (перегрев/непосильный битрейт), мс. */
    val encoderLagMs: Int,
    /** Сколько подтверждений пришло от сервера с начала соединения; null — платформа их не считает. */
    val acksTotal: Int? = null,
    /** Сколько кодеры отдают на самом деле — видео, звук и обвязка, кбит/с; null — платформа не измеряет. */
    val inputKbps: Int? = null,
)
