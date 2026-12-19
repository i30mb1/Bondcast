package n7.srtla.protocol

public object SrtlaCodec {
    private const val KEEPALIVE_LEN = 10


    /**
     * Keepalive со своей меткой времени: сервер возвращает его как есть. По метке видно, что это ответ
     * нам, — irlserver/srtla шлёт keepalive и сам, с нулями, а он не доказывает, что линк работает вверх.
     */
    public fun keepalive(sentAtNanos: Long): ByteArray {
        val out = ByteArray(KEEPALIVE_LEN)
        Bytes.putU16be(out, 0, PacketType.SRTLA_KEEPALIVE)
        for (i in 0 until 8) out[2 + i] = (sentAtNanos ushr (56 - 8 * i)).toByte()
        return out
    }

    /** Метка времени из keepalive; 0 — метки нет. */
    public fun keepaliveStamp(buf: ByteArray, len: Int): Long {
        if (len < KEEPALIVE_LEN) return 0L
        var stamp = 0L
        for (i in 0 until 8) stamp = (stamp shl 8) or (buf[2 + i].toLong() and 0xFF)
        return stamp
    }

    public fun reg1(id: ByteArray): ByteArray = reg(PacketType.SRTLA_REG1, id)

    public fun reg2(id: ByteArray): ByteArray = reg(PacketType.SRTLA_REG2, id)

    private fun reg(type: Int, id: ByteArray): ByteArray {
        require(id.size == PacketType.SRTLA_ID_LEN)
        val buf = ByteArray(2 + PacketType.SRTLA_ID_LEN)
        Bytes.putU16be(buf, 0, type)
        id.copyInto(buf, destinationOffset = 2)
        return buf
    }

    public fun reg2Id(buf: ByteArray, len: Int): ByteArray? {
        if (len != PacketType.REG2_LEN) return null
        return buf.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN)
    }
}
