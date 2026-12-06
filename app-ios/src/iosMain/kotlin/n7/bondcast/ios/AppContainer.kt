package n7.bondcast.ios

import n7.bondcast.bonding.srtlaClient
import n7.bondcast.chat.impl.chatController
import n7.bondcast.chat.twitch.twitchChat
import n7.bondcast.logging.Log
import n7.bondcast.logging.sessionLog
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.steps.stepsCounter
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamForeground
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.thermalMonitor
import platform.Foundation.NSBundle
import platform.UIKit.UIDevice

/**
 * Граф зависимостей iOS — тот же состав, что у AppGraph на Android, другие только фабрики
 * платформы и видеотракт: его везёт [MediaBridge] со Swift.
 */
internal class AppContainer(bridge: MediaBridge) {
    // пишем с самого старта: к моменту жалобы в настройках журнал системы уже прокрутится
    val sessionLog = sessionLog(header()).apply { start() }
    val settingsRepository = SettingsRepository()
    val thermalMonitor = thermalMonitor { Log.i("Thermal", it) }
    val thermalMitigations = ThermalMitigations()
    val obsController = ObsController(settingsRepository)
    val overlayCompositor = overlayCompositor()
    val stepsCounter = stepsCounter()
    val stepsOverlay = StepsOverlay()
    val twitchChat = twitchChat()
    val chatController = chatController(listOf(twitchChat.source), settingsRepository)
    val cameraHost = BridgeCameraHost(bridge)
    val streamController = StreamController(
        settingsRepository = settingsRepository,
        srtlaClient = srtlaClient(),
        mitigations = thermalMitigations,
        // Фоновой службы, как на Android, у iOS нет: свернул приложение — камера останавливается
        // системой. Эфир живёт, пока приложение на экране.
        foreground = object : StreamForeground {
            override fun start() = Unit

            override fun stop() = Unit
        },
        engineFactory = { initialCameraId ->
            BridgeStreamEngine(bridge, initialCameraId, onCameraOpened = cameraHost::onCameraChanged)
        },
    )

    private fun header(): String {
        val info = NSBundle.mainBundle.infoDictionary
        val version = info?.get("CFBundleShortVersionString") ?: "?"
        val build = info?.get("CFBundleVersion") ?: "?"
        val device = UIDevice.currentDevice
        return "Bondcast iOS $version ($build) · ${device.model} · ${device.systemName} ${device.systemVersion}"
    }
}
