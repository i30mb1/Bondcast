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
    /** Битрейт звука, который идёт на самом деле; null — платформа его не сообщает. */
    val audioKbps: Int? = null,
    /** Картинка замерла, чтобы дошёл голос. */
    val stillPicture: Boolean = false,
    /** Сколько кодеры отдают на самом деле — видео, звук и обвязка, кбит/с; null — платформа не измеряет. */
    val inputKbps: Int? = null,
    /** Сколько кадров видео в секунду уходит на самом деле (заданная частота — в настройках); null — платформа не считает. */
    val videoFps: Int? = null,
    /** Размер кадра, который уходит в эфир сейчас (лестница разрешений его меняет); null — платформа не сообщает. */
    val videoSize: VideoSize? = null,
)

public const val AUDIO_KBPS: Int = 128

/**
 * Тонкий звук: полоса 9,6 кГц, речь чистая. Ниже смысла нет — кадр и так влезает в один пакет TS, меньше одного не послать.
 */
public const val THIN_AUDIO_KBPS: Int = 48
