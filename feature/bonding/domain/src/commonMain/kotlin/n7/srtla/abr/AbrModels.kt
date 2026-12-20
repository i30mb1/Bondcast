package n7.srtla.abr

public data class AbrSample(
    val nowNanos: Long,
    val rttMs: Int,
    val sndBufferMs: Int,
    /** Сколько байт сервер подтвердил с начала соединения. Выброшенного по опозданию тут нет: вычитать его не надо. */
    val deliveredBytesTotal: Long,
    val pktLossTotal: Int,
    val pktDropTotal: Int,
    /** Очередь в линках бондинга, см. [LinksSignal]. */
    val linkQueueMs: Int = 0,
    /** Доля потока, которую нёс только что пропавший линк бондинга, см. [LinksSignal]. */
    val lostShare: Double = 0.0,
    /** Рядом есть сеть без очереди: поток сейчас перейдёт туда сам, см. [LinksSignal.freeLink]. */
    val freeLink: Boolean = false,
    /** Звук сейчас и правда идёт тонкий, см. [Sparing.thinAudio]. */
    val thinAudio: Boolean = false,
)

/** Столько с заголовками весит полный пакет SRT с TS. */
internal const val PACKET_BYTES = 1_360L

public data class AbrDecision(
    val targetKbps: Int,
    val changed: Boolean,
    val reason: String,
    val sparing: Sparing = Sparing.None,
    /**
     * На какую долю сверх [targetKbps] просить у кодера ради качества, 0–[QUALITY_EXTRA_MAX]: сеть с запасом. Учитывает её тот, кто
     * настраивает кодер, см. [encoderAskKbps].
     */
    val qualityExtra: Double = 0.0,
)

public data class AbrConfig(
    val minKbps: Int,
    val maxKbps: Int,
    /** Запас времени на доставку: пакет, прождавший в буфере дольше, выбрасывается. */
    val latencyMs: Int = 1_000,
    /**
     * Ниже [minKbps], но не ниже этого, опускаемся, только когда сеть не тянет и минимум. По умолчанию равно
     * минимуму: он жёсткий.
     */
    val floorKbps: Int = minKbps,
    /** Сколько уходит в сеть сверх видео: звук, обвязка TS и заголовки. */
    val extraKbps: Int = 0,
    /** То же при тонком звуке. */
    val thinExtraKbps: Int = extraKbps,
) {
    /**
     * С чего начинать эфир: не с потолка, чтобы не залить слабую сеть, — до обычного битрейта разгон в пару секунд. От потолка не
     * зависит: начинай мы с его трети, при 8000 сотовая на 1000 кбит/с захлёбывалась бы на первых же секундах.
     */
    val startKbps: Int get() = START_KBPS.coerceIn(minKbps, maxKbps)

    private companion object {
        const val START_KBPS = 1_500
    }
}
