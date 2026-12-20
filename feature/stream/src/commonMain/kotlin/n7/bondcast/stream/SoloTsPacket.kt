package n7.bondcast.stream

/**
 * Кадр, который вместе с заголовками влезает в один пакет MPEG-TS.
 *
 * StreamPack 3.2.0 такие кадры портит: дополнение до 188 байт он пишет поверх заголовка PES, и сервер кадр выбрасывает.
 * Обычный звук занимает три пакета, поэтому этого не видно, а весь выигрыш тонкого звука — как раз в одном пакете на кадр.
 * Такими же маленькими бывают и кадры неподвижной картинки.
 */
internal object SoloTsPacket {
    const val SIZE = 188
    const val AUDIO_STREAM = 0xC0
    const val VIDEO_STREAM = 0xE0

    private const val TS_HEADER = 4
    private const val PES_HEADER = 14
    private const val ROOM = SIZE - TS_HEADER - PES_HEADER

    /** Длина поля, его признаки и сами часы. */
    private const val CLOCK_FIELD = 8
    private const val TIMESTAMP_MASK = (1L shl 33) - 1

    fun fits(size: Int, withClock: Boolean): Boolean = size in 1..ROOM - (if (withClock) CLOCK_FIELD else 0)

    /** @param clockUs часы потока (PCR), мкс; их несёт дорожка видео. null — не нужны. */
    fun write(packet: ByteArray, pid: Int, counter: Int, streamId: Int, ptsUs: Long, payload: ByteArray, clockUs: Long?) {
        require(fits(payload.size, clockUs != null)) { "frame of ${payload.size} bytes does not fit one TS packet" }
        // всё свободное место — в поле адаптации перед PES: после него дополнять нельзя, там уже сам кадр
        val filler = ROOM - payload.size
        var at = 0
        fun put(value: Int) {
            packet[at++] = value.toByte()
        }
        put(0x47)
        put(0x40 or (pid shr 8 and 0x1F))
        put(pid)
        put((if (filler > 0) 0x30 else 0x10) or (counter and 0xF))
        if (filler > 0) put(filler - 1)
        if (filler > 1) {
            put(if (clockUs == null) 0 else 0x10)
            if (clockUs != null) {
                val ticks = clockUs * 27
                val base = ticks / 300 and TIMESTAMP_MASK
                val rest = (ticks % 300).toInt()
                for (shift in intArrayOf(25, 17, 9, 1)) put((base shr shift).toInt())
                put((base and 1).toInt() shl 7 or 0x7E or (rest shr 8))
                put(rest)
            }
            while (at < TS_HEADER + filler) put(0xFF)
        }
        put(0)
        put(0)
        put(1)
        put(streamId)
        val pesLength = payload.size + PES_HEADER - 6
        put(pesLength shr 8)
        put(pesLength)
        put(0x81)
        put(0x80)
        put(5)
        val pts = ptsUs * 9 / 100 and TIMESTAMP_MASK
        put(0x21 or (pts shr 29).toInt() and 0x2F)
        put((pts shr 22).toInt())
        put((pts shr 14).toInt() or 1)
        put((pts shr 7).toInt())
        put((pts shl 1).toInt() or 1)
        payload.copyInto(packet, at)
    }
}
