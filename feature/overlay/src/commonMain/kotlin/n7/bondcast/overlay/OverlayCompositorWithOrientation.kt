package n7.bondcast.overlay

/**
 * Разворачивает холст так, чтобы оверлеи рисовали в вертикальном кадре, не думая о повороте
 * сенсора и зеркале фронталки: сначала поворот вокруг центра буфера, затем зеркало.
 *
 * Границы оверлеев заданы в том же вертикальном кадре, поэтому [boundsAll] проходит как есть.
 */
internal class OverlayCompositorWithOrientation(
    private val origin: OverlayCompositor,
) : OverlayCompositor by origin {

    override fun drawAll(frame: OverlayFrame) {
        val canvas = frame.canvas
        val restore = canvas.save()
        val cx = frame.size.width / 2f
        val cy = frame.size.height / 2f
        // операции холста домножаются справа: зеркало объявлено первым, а к точке применится вторым
        if (frame.isMirror) canvas.scale(-1f, 1f, cx, cy)
        canvas.rotate(-frame.rotationDegrees.toFloat(), cx, cy)
        origin.drawAll(frame)
        canvas.restoreToCount(restore)
    }
}
