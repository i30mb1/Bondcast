package n7.bondcast.overlay

import kotlinx.coroutines.flow.Flow

public interface OverlayCompositor {
    public fun register(overlay: StreamOverlay, z: Int = 0)
    public fun unregister(overlay: StreamOverlay)
    public fun hasOverlays(): Boolean

    /** Изменился любой из оверлеев или их состав; первое событие — сразу. */
    public val changes: Flow<Unit>

    public fun drawAll(frame: OverlayFrame)

    /** Общие границы всех оверлеев в вертикальном кадре [size]; null — весь кадр (см. [StreamOverlay.bounds]). */
    public fun boundsAll(size: OverlaySize): OverlayRect?
}

public fun overlayCompositor(): OverlayCompositor = OverlayCompositorWithOrientation(OverlayCompositorImpl())
