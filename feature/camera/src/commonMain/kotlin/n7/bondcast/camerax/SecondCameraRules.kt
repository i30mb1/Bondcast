package n7.bondcast.camerax

import n7.bondcast.stream.CameraOption
import kotlin.math.roundToInt

/** Место врезки в кадре, в пикселях. */
public data class InsetRect(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Врезка в кадре [frameWidth]×[frameHeight].
 *
 * Ширина кратна 32: тогда высота 16:9 выходит целой и чётной. Камера сама уменьшает кадр до этого размера и на другой форме
 * роняет приложение, а цвет в кадре один на два пикселя — отсюда же чётные отступы.
 */
public fun PipLayout.insetRect(frameWidth: Int, frameHeight: Int): InsetRect {
    val place = coerced()
    val width = ((place.scale * frameWidth / INSET_WIDTH_STEP).roundToInt() * INSET_WIDTH_STEP).coerceAtLeast(INSET_WIDTH_STEP)
    val height = width * 9 / 16
    fun even(share: Float, frame: Int, side: Int) = ((share * frame).roundToInt() / 2 * 2).coerceIn(0, maxOf(0, (frame - side) / 2 * 2))
    return InsetRect(even(place.offsetX, frameWidth, width), even(place.offsetY, frameHeight, height), width, height)
}

/**
 * Камера для врезки к основной [mainId]: с другой стороны телефона и та, что вместе с ней работает. null — такой нет.
 *
 * @param current нынешние камеры по убыванию желания: при смене объектива врезка остаётся прежней, при смене сторон камеры
 * меняются местами, а не уходят на объектив, которого никто не выбирал
 */
public fun insetFor(
    mainId: String,
    cameras: List<CameraOption>,
    current: List<String>,
    canPair: (mainId: String, insetId: String) -> Boolean,
): String? {
    val main = cameras.firstOrNull { it.id == mainId } ?: return null
    val fits = cameras.filter { it.isFront != main.isFront && canPair(mainId, it.id) }.map { it.id }
    return current.firstOrNull { it in fits } ?: fits.firstOrNull()
}

/**
 * Зеркалить ли картинку на экране: себя стример привык видеть как в зеркале. Оверлеи на это не влияют, иначе картинка
 * переворачивалась бы перед глазами на каждый мем и донат: надписи в зеркальном кадре мост разворачивает отдельно.
 *
 * @param insetShown врезка уже в кадре, и зеркальной она встала бы не там, где её видят зрители и ведёт палец.
 * @param inWindow открыто окошко поверх других приложений: в нём тот же кадр, что и в эфире.
 */
public fun mirrorsPreview(mainIsFront: Boolean, insetShown: Boolean, inWindow: Boolean): Boolean =
    mainIsFront && !insetShown && !inWindow

private const val INSET_WIDTH_STEP = 32
