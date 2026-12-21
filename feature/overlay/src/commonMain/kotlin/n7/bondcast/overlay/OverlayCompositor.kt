package n7.bondcast.overlay

public interface OverlayCompositor {
    public fun register(overlay: StreamOverlay, z: Int = 0)
    public fun unregister(overlay: StreamOverlay)
    public fun hasOverlays(): Boolean
    public fun drawAll(frame: OverlayFrame)

    /** Общие границы всех оверлеев в вертикальном кадре [size]; null — весь кадр (см. [StreamOverlay.bounds]). */
    public fun boundsAll(size: OverlaySize): OverlayRect?
}

public fun overlayCompositor(): OverlayCompositor = OverlayCompositorWithOrientation(OverlayCompositorImpl())
