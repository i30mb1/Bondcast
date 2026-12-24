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
 * Зеркалить ли картинку на экране. Себя стример привык видеть как в зеркале, но зеркалится весь кадр сразу: врезка и шаги
 * уже в нём, и они встали бы не там, где их видят зрители и ведёт палец.
 */
public fun mirrorsPreview(mainIsFront: Boolean, insetShown: Boolean, overlayShown: Boolean): Boolean =
    mainIsFront && !insetShown && !overlayShown

/**
 * То же правило, но с памятью об эфире: был в нём оверлей — не зеркалим уже до конца. Мемы и донаты приходят и уходят сами,
 * и картинка перед глазами переворачивалась бы на каждый.
 */
public class PreviewMirror {
    private var hadOverlay = false

    /** @param onAir эфир начали и не завершили; переподключение — тот же эфир */
    public fun isOn(mainIsFront: Boolean, insetShown: Boolean, overlayShown: Boolean, onAir: Boolean): Boolean {
        hadOverlay = onAir && (hadOverlay || overlayShown)
        return mirrorsPreview(mainIsFront, insetShown, overlayShown || hadOverlay)
    }
}

private const val INSET_WIDTH_STEP = 32
