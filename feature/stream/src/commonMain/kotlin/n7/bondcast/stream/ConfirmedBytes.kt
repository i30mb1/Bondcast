package n7.bondcast.stream

import kotlin.concurrent.Volatile
import kotlin.math.max

/**
 * Сколько байт сервер подтвердил вовремя: отдали libsrt − ещё лежит в её буфере − она выбросила по опозданию.
 *
 * Готового счётчика в статистике нет. «Отправлено минус в пути» им не служит: выброшенное тоже уходит из пути, и на
 * мёртвом соединении такое число росло как ни в чём не бывало.
 */
internal class ConfirmedBytes {
    // пишет поток кодера, читает опрос статистики
    @Volatile
    private var sent = 0L

    /** Отдано libsrt всего, вместе с заголовками. */
    val sentBytes: Long get() = sent
    private var confirmed = 0L

    fun onSent(payloadBytes: Int) {
        sent += payloadBytes + HEADER_BYTES
    }

    /** @param bufferBytes сколько лежит в буфере отправки; null — libsrt сейчас не ответила. */
    fun total(bufferBytes: Int?, droppedBytes: Long): Long {
        // не убывает: пакет мог попасть в буфер, а в sent ещё не попасть
        if (bufferBytes != null) confirmed = max(confirmed, sent - bufferBytes - droppedBytes)
        return confirmed
    }

    private companion object {
        /** SRT, UDP и IP: libsrt считает байты вместе с ними. */
        const val HEADER_BYTES = 44
    }
}
