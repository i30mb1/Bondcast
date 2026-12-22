package n7.srtla.scheduler

import kotlin.math.max
import kotlin.math.min

/**
 * Разгон сети, которую взяли из запаса. Проба в три пакета говорит, что сеть пуста, но не что она быстра: короткую пачку сотовая
 * отдаёт сразу, а долгий поток режет. 22.12.2026 Wi-Fi замер на секунду, и в сотовую на 170 кбит/с разом ушло 262 пакета — она
 * везла их 16 секунд, а 205 выбросили как опоздавшие.
 *
 * Поэтому без ответа линк держит не больше [allowed] пакетов: сперва столько, сколько уходит за два его ответа, а дальше с каждым
 * подтверждённым на один больше — за круг вдвое. Быстрая сеть поток берёт сразу, а слабая сама себя не заваливает: ответы пошли с
 * очередью — дальше не разгоняем.
 *
 * Счёт пакетов свой, вместе с повторами: [LinkState.unanswered] подтверждённый повтор не узнаёт, и после пачки повторов свободный
 * линк секунду выглядел бы занятым.
 */
internal class SpareRamp(private val params: ReserveParams?) {
    private var allowed = params?.rampPackets ?: 0
    private var usedAtNanos = 0L
    private val sentNanos = LongArray(LOG_SIZE)
    private var confirmed = 0

    /** Сколько пакетов всего ушло по линку. */
    var sent = 0
        private set

    /** Можно ли дать ещё пакет. */
    val open: Boolean get() = params == null || allowed >= params.rampFullPackets || sent - confirmed < allowed

    fun onSent(nowNanos: Long) {
        sentNanos[sent++ % LOG_SIZE] = nowNanos
    }

    /**
     * Дошёл [upTo]-й по счёту пакет: порядок внутри линка сохраняется, и всё, что ушло раньше, дошло или потеряно. [normNanos] — за
     * сколько линк отвечает без очереди.
     */
    fun onConfirmed(upTo: Int, normNanos: Long, nowNanos: Long) {
        val packets = upTo - confirmed
        if (packets <= 0) return
        confirmed = upTo
        if (params == null || sent - upTo >= LOG_SIZE) return
        val queue = nowNanos - sentNanos[(upTo - 1) % LOG_SIZE] - normNanos
        if (queue <= params.rampQueueNanos) allowed = min(allowed + packets, params.rampFullPackets)
    }

    /** То же, но известно только, сколько их дошло: номер уходил по линку дважды, и чей это ответ, не понять. */
    fun onConfirmedSome(packets: Int, normNanos: Long, nowNanos: Long) = onConfirmed(min(sent, confirmed + packets), normNanos, nowNanos)

    /** Линк ответил на keepalive: без ответа не больше [unanswered]. */
    fun onEcho(unanswered: Int) {
        confirmed = max(confirmed, sent - unanswered)
    }

    /**
     * Поток ушёл по запасному. После простоя прежний разгон ничего не значит, начинаем заново: [perSecond] — сколько пакетов в секунду
     * идёт в эфир, [answerNanos] — за сколько эта сеть обычно отвечает.
     */
    fun onSpareSent(perSecond: Double, answerNanos: Long, nowNanos: Long) {
        if (params == null) return
        if (nowNanos - usedAtNanos > params.rampForgetNanos) {
            // сервер подтверждает каждый десятый: ответ на первый пакет придёт вместе с десятым
            val round = ACK_BATCH + (perSecond * min(answerNanos, params.rampAnswerMaxNanos) / 1e9).toInt()
            // вдвое: вместе с потоком сразу пойдут и повторы всего, что застряло в главной
            allowed = max(params.rampPackets, round * 2)
        }
        usedAtNanos = nowNanos
    }

    fun restart() {
        allowed = params?.rampPackets ?: 0
        usedAtNanos = 0L
    }

    fun reset() {
        restart()
        confirmed = sent
    }

    private companion object {
        const val ACK_BATCH = 10
        const val LOG_SIZE = 512
    }
}
