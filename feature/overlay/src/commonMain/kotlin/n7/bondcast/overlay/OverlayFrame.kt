package n7.bondcast.overlay

/** Размер буфера в пикселях. */
public data class OverlaySize(public val width: Int, public val height: Int)

/**
 * Прямоугольник в пикселях вертикального кадра — та его часть, в которой оверлей что-то рисует.
 *
 * Нужен там, где слой наложения отдельный от кадра (iOS): по нему рисуется и передаётся картинка
 * размером с бейдж, а не с весь кадр.
 */
public data class OverlayRect(
    public val left: Float,
    public val top: Float,
    public val right: Float,
    public val bottom: Float,
) {
    public fun union(other: OverlayRect): OverlayRect = OverlayRect(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom),
    )

    /** Раздаться во все стороны на [by] — запас под обводку по краю и сглаживание. */
    public fun inflate(by: Float): OverlayRect = OverlayRect(left - by, top - by, right + by, bottom + by)
}

public data class OverlayFrame(
    public val canvas: OverlayCanvas,
    public val size: OverlaySize,
    public val rotationDegrees: Int,
    public val isMirror: Boolean,
) {
    public val uprightSize: OverlaySize =
        if (rotationDegrees == 90 || rotationDegrees == 270) OverlaySize(size.height, size.width) else size

    /**
     * Левый верхний угол вертикального кадра в координатах холста — начало отсчёта для оверлеев.
     *
     * Компоситор поворачивает холст вокруг центра буфера, поэтому при повороте на 90/270 буфер и
     * вертикальный кадр меняются сторонами, и (0,0) уезжает за границу картинки. Смещение на
     * полуразницу сторон возвращает начало отсчёта в угол кадра; при повороте 0/180 оно нулевое.
     */
    public val uprightLeft: Float = (size.width - uprightSize.width) / 2f
    public val uprightTop: Float = (size.height - uprightSize.height) / 2f
}
