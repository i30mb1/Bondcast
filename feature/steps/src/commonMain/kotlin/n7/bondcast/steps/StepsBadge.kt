package n7.bondcast.steps

import n7.bondcast.overlay.OverlayLayout
import n7.bondcast.overlay.OverlayPoint

/**
 * Рамка шагомера в кадре.
 *
 * Размеры заданы в дизайн-единицах кадра высотой [OverlayLayout.DESIGN_HEIGHT] и масштабируются по
 * высоте кадра — так рамка одинаково выглядит и в 1080p, и в 720p. Позиция хранится долями кадра:
 * превью на экране вписано в то же соотношение, что и эфир, поэтому доля на экране равна доле в
 * эфире, и рамка встаёт у зрителей ровно туда, куда её перетащили (тот же приём, что у врезки PiP).
 */
public object StepsBadge {

    public const val WIDTH: Float = 300f
    public const val HEIGHT: Float = 96f

    /**
     * Место по умолчанию — верх справа, левее ряда кнопок.
     *
     * Слева вверху наклейка и окна, слева внизу чат, по центру внизу кнопка эфира: там рамку закрывает, и её не видно и не
     * ухватить. Правее нельзя: на стоящем телефоне и на складном кадр доходит до края экрана, и рамка ушла бы под кнопки.
     */
    public const val DEFAULT_X: Float = 0.66f
    public const val DEFAULT_Y: Float = 0.1f

    /** Прежние места по умолчанию: первое закрывала наклейка «не в эфире», второе — чат. */
    private val LEGACY_DEFAULTS = listOf(OverlayPoint(0.04f, 0.08f), OverlayPoint(0.04f, 0.78f))

    /**
     * Переезд дефолта: у тех, кто уже включал шагомер, старое место успело сохраниться в настройках,
     * и новый дефолт сам по себе их бы не сдвинул. Двигаем только нетронутое место — если рамку уже
     * перетаскивали куда-то ещё, оставляем как есть.
     */
    public fun migrated(position: OverlayPoint): OverlayPoint = if (position in LEGACY_DEFAULTS) OverlayPoint(DEFAULT_X, DEFAULT_Y) else position

    /** Доля ширины кадра, которую занимает рамка. */
    public fun widthFraction(frameWidth: Float, frameHeight: Float): Float = if (frameWidth <= 0f) 0f else WIDTH * frameHeight / OverlayLayout.DESIGN_HEIGHT / frameWidth

    /** Доля высоты кадра, которую занимает рамка. */
    public fun heightFraction(): Float = HEIGHT / OverlayLayout.DESIGN_HEIGHT

    /** Не даёт утащить рамку за границу кадра — иначе часть числа обрежется в эфире. */
    public fun coerce(position: OverlayPoint, frameWidth: Float, frameHeight: Float): OverlayPoint {
        val maxX = (1f - widthFraction(frameWidth, frameHeight)).coerceAtLeast(0f)
        val maxY = (1f - heightFraction()).coerceAtLeast(0f)
        return OverlayPoint(position.x.coerceIn(0f, maxX), position.y.coerceIn(0f, maxY))
    }
}
