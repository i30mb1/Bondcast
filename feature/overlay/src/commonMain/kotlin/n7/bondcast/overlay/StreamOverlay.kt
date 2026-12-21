package n7.bondcast.overlay

public interface StreamOverlay {
    public fun draw(frame: OverlayFrame)

    /**
     * Куда оверлей рисует в вертикальном кадре [size] — в тех же координатах, в которых он рисует
     * (поправку на поворот буфера делает компоситор, её учитывать не надо).
     *
     * Нужно там, где оверлеи идут отдельным слоем поверх кадра (iOS): слой делается размером с
     * этот прямоугольник, а не с кадр. null — границы неизвестны, слой придётся делать во весь кадр.
     */
    public fun bounds(size: OverlaySize): OverlayRect? = null
}
