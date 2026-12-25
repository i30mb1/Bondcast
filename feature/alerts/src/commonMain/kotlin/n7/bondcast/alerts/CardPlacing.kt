package n7.bondcast.alerts

import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.settings.CardPlace

/** Где в кадре [frame] окажется карточка [width]×[height]. */
public fun CardPlace.rect(width: Float, height: Float, frame: OverlaySize): OverlayRect {
    val left = (frame.width - width) * x
    val top = (frame.height - height) * y
    return OverlayRect(left, top, left + width, top + height)
}

/** Место, при котором середина карточки — в точке ([centerX], [centerY]) кадра. У края карточка останавливается. */
public fun cardPlaceAt(centerX: Float, centerY: Float, width: Float, height: Float, frame: OverlaySize): CardPlace =
    CardPlace(share(centerX, width, frame.width), share(centerY, height, frame.height))

private fun share(center: Float, length: Float, whole: Int): Float {
    val free = whole - length
    return if (free < 1f) 0.5f else ((center - length / 2f) / free).coerceIn(0f, 1f)
}
