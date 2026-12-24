package n7.bondcast.memes

import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.settings.MemePlace

/** Широкий мем шире, чем высок: предел ширины растёт вместе с высотой, пока не займёт весь кадр. */
private const val WIDTH_PER_HEIGHT = 16f / 9f

/** Где в кадре [frame] окажется картинка [picture]. */
public fun MemePlace.rect(picture: OverlaySize, frame: OverlaySize): OverlayRect {
    val scale = minOf(
        frame.height * size / picture.height,
        frame.width * (size * WIDTH_PER_HEIGHT).coerceAtMost(1f) / picture.width,
    )
    val left = (frame.width - picture.width * scale) * x
    val top = (frame.height - picture.height * scale) * y
    return OverlayRect(left, top, left + picture.width * scale, top + picture.height * scale)
}

/** Размер, после которого картинка уже не растёт: упёрлась в край кадра. */
public fun largestMeme(picture: OverlaySize, frame: OverlaySize): Float =
    maxOf(1f / WIDTH_PER_HEIGHT, frame.width.toFloat() * picture.height / (frame.height.toFloat() * picture.width)).coerceAtMost(1f)

/** Место, при котором середина картинки — в точке ([centerX], [centerY]) кадра. У края картинка останавливается. */
public fun memePlaceAt(centerX: Float, centerY: Float, size: Float, picture: OverlaySize, frame: OverlaySize): MemePlace {
    val place = MemePlace(size = size.coerceIn(MemePlace.MIN_SIZE, 1f))
    val rect = place.rect(picture, frame)
    return place.copy(
        x = share(centerX, rect.right - rect.left, frame.width),
        y = share(centerY, rect.bottom - rect.top, frame.height),
    )
}

private fun share(center: Float, length: Float, whole: Int): Float {
    val free = whole - length
    return if (free < 1f) 0.5f else ((center - length / 2f) / free).coerceIn(0f, 1f)
}
