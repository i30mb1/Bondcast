package n7.srtla.scheduler

import kotlin.math.max

/** Роль одного линка для [LinkReserve]. Начинает он с запаса: пока есть кому нести поток, сперва проба. */
internal class SpareState(params: ReserveParams?) {
    val ramp = SpareRamp(params)
    var working = false

    /** Уже работал или провалил пробу. У нового — false: показывать человеку, что он в запасе, рано. */
    var tried = false
    var workSinceNanos = 0L

    /** С какого времени линк отстаёт без перерыва. */
    var lagSinceNanos = 0L

    /** Пауза между пробами и когда она кончится. */
    var holdNanos = 0L
    var holdUntilNanos = 0L

    /** Сколько пакетов потока ещё скопировать в пробу. */
    var probeLeft = 0
    var probeBig = false

    /** Метка keepalive, замыкающего пробу: его ответ приходит, когда все её пакеты прошли. 0 — не ждём. */
    var probeStampNanos = 0L

    /** За сколько линк довозит один пакет: по последней пробе или по очереди, с которой ушёл в запас. 0 — не знаем. */
    var packetNanos = 0L

    /**
     * Когда при такой скорости он довезёт всё, что ему дали. Своя оценка, а не ответы линка: сервер
     * подтверждает каждый десятый пакет, на 100 кбит/с это раз в секунду.
     */
    private var busyUntilNanos = 0L

    fun backlogNanos(nowNanos: Long): Long = max(0L, busyUntilNanos - nowNanos)

    fun onQueue(queueNanos: Long, packets: Int, nowNanos: Long) {
        packetNanos = max(1L, queueNanos / max(1, packets))
        busyUntilNanos = nowNanos + queueNanos
    }

    fun onPacket(nowNanos: Long) {
        busyUntilNanos = max(busyUntilNanos, nowNanos) + packetNanos
    }

    fun stopProbe() {
        probeLeft = 0
        probeBig = false
        probeStampNanos = 0L
    }

    fun reset() {
        ramp.reset()
        stopProbe()
        working = false
        tried = false
        workSinceNanos = 0L
        lagSinceNanos = 0L
        holdNanos = 0L
        holdUntilNanos = 0L
        packetNanos = 0L
        busyUntilNanos = 0L
    }
}
