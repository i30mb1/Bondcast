package n7.bondcast.memes

import n7.bondcast.overlay.OverlayPicture
import okio.FileHandle

/** Распаковка кадров своей платформы. */
internal interface PictureDecoder {
    /** Пустая картинка, в которую потом распаковываются кадры. */
    fun blank(width: Int, height: Int): OverlayPicture

    /** WebP из первых [length] байт — в [into], без новой памяти. false — кадр битый или другого размера. */
    fun decode(bytes: ByteArray, length: Int, into: OverlayPicture): Boolean
}

/** Держит кольцо полным: распаковывает кадры наперёд, а опоздавшие пропускает. Зовут из одного потока. */
internal class FrameFeeder(
    private val file: FileHandle,
    private val pack: FramePack,
    private val ring: FrameRing,
    private val decoder: PictureDecoder,
) {
    private val buffer = ByteArray(pack.maxFrameBytes)
    private var last = -1L

    /**
     * Распаковать один кадр. @return через сколько мс звать снова; 0 — сразу, [NEVER] — кадр один, и он готов.
     * @throws IllegalArgumentException не читается самый первый кадр: показывать нечего.
     */
    fun feed(positionMs: Long): Long {
        if (last >= 0 && pack.steps == 1) return NEVER
        val step = maxOf(last + 1, pack.stepAt(positionMs))
        val slot = ring.vacate(positionMs) ?: return ring.nextStart(positionMs)?.let { (it - positionMs).coerceAtLeast(1) } ?: 1
        val length = pack.read(file, step, buffer)
        val isGood = decoder.decode(buffer, length, slot.picture)
        require(isGood || last >= 0) { "первый кадр не распаковался" }
        last = step
        val start = pack.startOf(step)
        // битый кадр в середине — на экране останется прошлый; дальше не спешим, иначе пачка битых заняла бы процессор
        if (!isGood) return (start - positionMs).coerceAtLeast(1)
        ring.publish(slot, start)
        return 0
    }

    companion object {
        const val NEVER = Long.MAX_VALUE
    }
}
