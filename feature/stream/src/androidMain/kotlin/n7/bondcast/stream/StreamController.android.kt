package n7.bondcast.stream

import android.app.Application
import n7.bondcast.bonding.SrtlaClient
import n7.bondcast.home.HomeRoute
import n7.bondcast.overlay.FrameShaders
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.uvc.usbCameraMonitor

/** Контроллер эфира на Android: пайплайн StreamPack и монитор USB-камеры. */
public fun StreamController(
    application: Application,
    settingsRepository: SettingsRepository,
    srtlaClient: SrtlaClient,
    mitigations: ThermalMitigations,
    foreground: StreamForeground,
    overlayCompositor: OverlayCompositor,
    shaders: FrameShaders,
    homeRoute: HomeRoute,
    observer: StreamObserver = StreamObserver.None,
): StreamController {
    val usbMonitor = usbCameraMonitor(application)
    return StreamController(
        settingsRepository = settingsRepository,
        srtlaClient = srtlaClient,
        mitigations = mitigations,
        foreground = foreground,
        engineFactory = { initialCameraId ->
            StreamEngineWithHomeAddress(StreamPackEngine(application, overlayCompositor, shaders, initialCameraId), homeRoute)
        },
        usbCameraConnected = usbMonitor.connected,
        observer = observer,
        networkArrivals = networkArrivals(application),
        onClose = { usbMonitor.close() },
    )
}
