package n7.bondcast.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/** За что взялся палец на экране «Место на кадре». */
internal enum class Grab { CARD, MEME, MEME_SIZE }

/**
 * Насколько можно промахнуться, в пикселях.
 *
 * @param slack мимо края мема или карточки.
 * @param grip от середины кружка размера: сам кружок, он виден и поверх карточки.
 * @param gripTouch то же там, где карточки нет.
 */
internal class GrabReach(val slack: Float, val grip: Float, val gripTouch: Float)

/**
 * За что взялся палец в точке [point]; null — мимо всего. Карточка лежит поверх мема, а кружок размера — поверх карточки.
 *
 * @param meme null — мема на экране нет.
 */
internal fun grabAt(point: Offset, meme: Rect?, card: Rect, reach: GrabReach): Grab? {
    val fromGrip = meme?.let { (point - it.bottomRight).getDistance() } ?: Float.MAX_VALUE
    // у маленького мема кружок рядом с серединой, а взяли его за неё
    val isGripCloser = meme != null && fromGrip < (point - meme.center).getDistance()
    return when {
        isGripCloser && fromGrip < reach.grip -> Grab.MEME_SIZE
        point in card.inflate(reach.slack) -> Grab.CARD
        isGripCloser && fromGrip < reach.gripTouch -> Grab.MEME_SIZE
        meme != null && (fromGrip < reach.gripTouch || point in meme.inflate(reach.slack)) -> Grab.MEME
        else -> null
    }
}
