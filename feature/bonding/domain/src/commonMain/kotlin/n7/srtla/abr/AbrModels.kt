package n7.srtla.abr

public data class AbrSample(
    val nowNanos: Long,
    val rttMs: Int,
    val sndBufferMs: Int,
    /** Сколько байт ушло и подтверждено с начала соединения, без повторов. Выброшенное по опозданию тоже тут. */
    val deliveredBytesTotal: Long,
    val pktLossTotal: Int,
    val pktDropTotal: Int,
    /** Очередь в линках бондинга, см. [LinksSignal]. */
    val linkQueueMs: Int = 0,
    /** Доля потока, которую нёс только что пропавший линк бондинга, см. [LinksSignal]. */
    val lostShare: Double = 0.0,
    /** Сколько пакетов бондинг не отдал сети, чтобы не опоздали. Сервер считает их потерями, но это не потери. */
    val pktHeldTotal: Int = 0,
)

/** Столько с заголовками весит полный пакет SRT с TS. */
internal const val PACKET_BYTES = 1_360L

/**
 * Сколько дошло на самом деле. Выбросив опоздавшее, libsrt сдвигает и номер подтверждённого, поэтому в
 * deliveredBytesTotal выброшенное выглядит доставленным: на прогулке 19.12.2026 — полтора мегабита вместо ста килобит.
 */
internal fun AbrSample.arrivedBytes(): Long = deliveredBytesTotal - pktDropTotal * PACKET_BYTES

public data class AbrDecision(
    val targetKbps: Int,
    val changed: Boolean,
    val reason: String,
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
) {
    /** С чего начинать эфир: не с потолка, чтобы не залить слабую сеть, — до него разгон в пару секунд. */
    val startKbps: Int get() = maxOf(START_KBPS, maxKbps / 3).coerceIn(minKbps, maxKbps)

    private companion object {
        const val START_KBPS = 1_500
    }
}
