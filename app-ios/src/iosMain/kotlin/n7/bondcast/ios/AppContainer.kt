package n7.bondcast.ios

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import n7.bondcast.alerts.donationDesk
import n7.bondcast.alerts.donationsPanel
import n7.bondcast.alerts.viewerMessages
import n7.bondcast.bonding.net.homeInterface
import n7.bondcast.bonding.srtlaClient
import n7.bondcast.camerax.CameraHeat
import n7.bondcast.chat.impl.chatController
import n7.bondcast.chat.twitch.twitchChat
import n7.bondcast.donations.donationAlerts
import n7.bondcast.home.homeProbe
import n7.bondcast.home.homeRoute
import n7.bondcast.home.homeSearch
import n7.bondcast.logging.Log
import n7.bondcast.logging.sessionLog
import n7.bondcast.memes.memeController
import n7.bondcast.memes.serverTalk
import n7.bondcast.memes.stage
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.rewards.rewardDesk
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.steps.stepsCounter
import n7.bondcast.stream.LocalAccess
import n7.bondcast.settings.forAir
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.MemesOfStream
import n7.bondcast.stream.ServerTroubles
import kotlinx.coroutines.flow.map
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamEngineWithHomeAddress
import n7.bondcast.stream.StreamForeground
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.donationWords
import n7.bondcast.stream.messageSample
import n7.bondcast.stream.networkArrivals
import n7.bondcast.telemetry.telemetry
import n7.bondcast.thermal.HeatAlert
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.ThermalStatus
import n7.bondcast.thermal.alert
import n7.bondcast.thermal.thermalMonitor
import n7.bondcast.ui.DonationsPart
import n7.bondcast.voice.voice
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

    // сервер сам называет свой новый домашний адрес — QR-код второй раз не нужен
    private val homeSearch = homeSearch { server, hosts ->
        CoroutineScope(Dispatchers.Default).launch { settingsRepository.saveHome(server, hosts) }
    }
    private val homeRoute = homeRoute(homeSearch, ::homeInterface)
    val thermalMonitor = thermalMonitor { Log.i("Thermal", it) }
    val thermalMitigations = ThermalMitigations()
    val obsController = ObsController(settingsRepository, homeRoute)
    val overlayCompositor = overlayCompositor()
    val stepsCounter = stepsCounter()
    val stepsOverlay = StepsOverlay()
    val twitchChat = twitchChat()
    val chatController = chatController(listOf(twitchChat.source), settingsRepository)
    val cameraHost = BridgeCameraHost(bridge)
    val telemetry = telemetry(settingsRepository, thermalMonitor, homeRoute)
    val streamController = StreamController(
        settingsRepository = settingsRepository,
        srtlaClient = srtlaClient(homeSearch),
        mitigations = thermalMitigations,
        // Фоновой службы, как на Android, у iOS нет и не нужно: свёрнутый эфир держат фоновый звук
        // и окошко «картинки в картинке», см. HaishinMediaBridge.
        foreground = object : StreamForeground {
            override fun start() = bridge.setWindowWanted(true)

            override fun stop() = bridge.setWindowWanted(false)
        },
        engineFactory = { initialCameraId ->
            StreamEngineWithHomeAddress(
                BridgeStreamEngine(bridge, initialCameraId, onCameraOpened = cameraHost::onCameraChanged, openCamera = cameraHost::open),
                homeRoute,
            )
        },
        observer = telemetry,
        networkArrivals = networkArrivals(),
    )

    init {
        cameraHost.follow(
            onAir = streamController.phase.map { it != StreamPhase.Idle },
            heat = thermalMonitor.states().map {
                when {
                    it.alert != HeatAlert.BAD -> CameraHeat.NORMAL
                    it.status >= ThermalStatus.CRITICAL -> CameraHeat.CRITICAL
                    else -> CameraHeat.HOT
                }
            },
        )
    }

    val serverTroubles = ServerTroubles(
        streamController.phase,
        settingsRepository.settings,
        homeProbe(homeSearch, ::homeInterface),
        access = { LocalAccess.UNKNOWN },
    )

    val linkWatch = LinkWatch(streamController)
    private val cameraAway = MutableStateFlow(false).also { away -> bridge.setOnCameraAway { away.value = it } }
    private val stage = stage()
    private val voice = voice(settingsRepository, homeRoute)
    private val messages = viewerMessages(stage, overlayCompositor, settingsRepository, voice, ::donationWords, ::messageSample)
    private val memeController = memeController(settingsRepository, homeRoute, overlayCompositor, stage, messages, faceStage(bridge))
    val memes = MemesOfStream(
        memeController,
        rewardDesk(settingsRepository, homeRoute, twitchChat.rewards, memeController),
        twitchChat.rewards,
        streamController,
        settingsRepository,
        cameraAway,
    ).apply { start() }

    // идёт ли эфир, донаты узнают от мемов: очередь у них общая
    val donations = donationDesk(
        settingsRepository,
        overlayCompositor,
        stage,
        donationAlerts(),
        voice,
        ::donationWords,
    ).apply { start() }
    val donationsPart = DonationsPart(
        donations,
        donationsPanel(settingsRepository, serverTalk(homeRoute), donations, streamController.phase.map { it != StreamPhase.Idle }).apply { start() },
    )

    init {
        // начатое на сайте Twitch видно и здесь, поэтому слушаем сразу, а не с первого открытия
        twitchChat.voting.start()
    }

    // настройки нужны насосу синхронно (размер кадра), поэтому держим их последнее значение
    private val settingsState = settingsRepository.settings
        .map { it.forAir() }
        .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, null)
    val overlayPump = OverlayPump(bridge, overlayCompositor, settingsState).apply { start() }

    private fun header(): String {
        val info = NSBundle.mainBundle.infoDictionary
        val version = info?.get("CFBundleShortVersionString") ?: "?"
        val build = info?.get("CFBundleVersion") ?: "?"
        val device = UIDevice.currentDevice
        return "Bondcast iOS $version ($build) · ${device.model} · ${device.systemName} ${device.systemVersion}"
    }
}
