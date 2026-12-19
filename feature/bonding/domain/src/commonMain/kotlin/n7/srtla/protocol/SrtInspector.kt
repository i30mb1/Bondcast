package n7.srtla.protocol

public object SrtInspector {

    public const val MAX_NAK_RANGE: Long = 1L shl 16
    private const val REXMIT_BIT = 0x04

    public fun srtType(buf: ByteArray, len: Int): Int {
        if (len < 2) return 0
        return Bytes.u16be(buf, 0)
    }

    public fun srtDataSeqnum(buf: ByteArray, len: Int): Int {
        if (len < 4) return -1
        val word = Bytes.i32be(buf, 0)
        return if (word < 0) -1 else word
    }

    /** Пакет с данными отправлен повторно: бит R во втором слове заголовка. */
    public fun isRetransmit(buf: ByteArray, len: Int): Boolean = len >= 8 && buf[0] >= 0 && buf[4].toInt() and REXMIT_BIT != 0

    /** Когда пакет попал в буфер отправки: микросекунды от начала соединения, 32 бита. 0 — метки нет. */
    internal fun stampMicros(buf: ByteArray, len: Int): Int = if (len < 16) 0 else Bytes.i32be(buf, 8)

    /** Сокет получателя: у каждого соединения свой. */
    internal fun socketId(buf: ByteArray, len: Int): Int = if (len < 16) 0 else Bytes.i32be(buf, 12)

    internal fun markRetransmit(buf: ByteArray) {
        buf[4] = (buf[4].toInt() or REXMIT_BIT).toByte()
    }

    /** Ответ на рукопожатие с отказом: тип от 1000, у согласия он 1 или отрицательный. */
    /** Первый шаг рукопожатия. */
    internal fun isHandshakeInduction(buf: ByteArray, len: Int): Boolean = len >= 40 && Bytes.i32be(buf, 36) == 1

    internal fun isHandshakeReject(buf: ByteArray, len: Int): Boolean = len >= 40 && Bytes.i32be(buf, 36) >= 1000

    public fun srtAckLastAck(buf: ByteArray, len: Int): Int {
        if (len < 20) return -1
        return Bytes.i32be(buf, 16)
    }

    /** Отличает NAK от его копии с другого линка: метка времени и первый потерянный номер. 0 — пакет короткий. */
    internal fun nakKey(buf: ByteArray, len: Int): Long {
        if (len < 20) return 0L
        return (Bytes.i32be(buf, 8).toLong() shl 32) or (Bytes.i32be(buf, 16).toLong() and 0xFFFFFFFFL)
    }

    public fun srtlaAckSeqnums(buf: ByteArray, len: Int): IntArray {
        val words = len / 4
        if (words <= 1) return IntArray(0)
        val out = IntArray(words - 1)
        for (i in 1 until words) {
            out[i - 1] = Bytes.i32be(buf, i * 4)
        }
        return out
    }

    // inline: тело встраивается в SrtlaScheduler (единственный вызыватель), seqnum не боксится в Integer
    internal inline fun srtlaAckSeqnums(buf: ByteArray, len: Int, onSeqnum: (Int) -> Unit) {
        val words = len / 4
        var i = 1
        while (i < words) {
            onSeqnum(Bytes.i32be(buf, i * 4))
            i++
        }
    }

    public fun nakLostSeqnums(buf: ByteArray, len: Int): IntArray {
        val words = len / 4
        var count = 0
        var i = 4
        while (i < words) {
            val id = Bytes.i32be(buf, i * 4)
            if (id < 0) {
                val start = id and 0x7FFFFFFF
                val end = if (i + 1 < words) Bytes.i32be(buf, (i + 1) * 4) else start
                if (end >= start && end.toLong() - start.toLong() <= MAX_NAK_RANGE) count += end - start + 1
                i++
            } else {
                count++
            }
            i++
        }
        if (count == 0) return IntArray(0)
        val out = IntArray(count)
        var o = 0
        i = 4
        while (i < words) {
            val id = Bytes.i32be(buf, i * 4)
            if (id < 0) {
                val start = id and 0x7FFFFFFF
                val end = if (i + 1 < words) Bytes.i32be(buf, (i + 1) * 4) else start
                if (end >= start && end.toLong() - start.toLong() <= MAX_NAK_RANGE) {
                    var lost = start
                    while (lost <= end) {
                        out[o++] = lost
                        lost++
                    }
                }
                i++
            } else {
                out[o++] = id
            }
            i++
        }
        return out
    }

    // inline: тело встраивается в SrtlaScheduler (единственный вызыватель), seqnum не боксится в Integer
    internal inline fun nakLostSeqnums(buf: ByteArray, len: Int, onSeqnum: (Int) -> Unit) {
        val words = len / 4
        var i = 4
        while (i < words) {
            val id = Bytes.i32be(buf, i * 4)
            if (id < 0) {
                val start = id and 0x7FFFFFFF
                val end = if (i + 1 < words) Bytes.i32be(buf, (i + 1) * 4) else start
                if (end >= start && end.toLong() - start.toLong() <= MAX_NAK_RANGE) {
                    var lost = start
                    while (lost <= end) {
                        onSeqnum(lost)
                        lost++
                    }
                }
                i++
            } else {
                onSeqnum(id)
            }
            i++
        }
    }
}
