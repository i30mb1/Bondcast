package n7.bondcast.settings

/**
 * Место мемов в кадре.
 *
 * [x] и [y] — доли свободного места, а не кадра: 0 — вплотную к левому или верхнему краю, 0.5 — посередине, 1 — вплотную к
 * правому или нижнему. Мемы бывают узкие и широкие, и так за край не выходит ни один, а прижатые к углу прижаты все.
 *
 * @param size высота самого высокого мема в долях кадра; 1 — во весь кадр.
 */
public data class MemePlace(val x: Float = 0.5f, val y: Float = 1f / 11, val size: Float = 0.45f) {
    public companion object {
        public const val MIN_SIZE: Float = 0.1f
        public val FULL: MemePlace = MemePlace(0.5f, 0.5f, 1f)
    }
}
