package n7.bondcast

import android.app.Application
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import n7.bondcast.alerts.donationDesk
import n7.bondcast.alerts.donationsPanel
import n7.bondcast.alerts.viewerMessages
import n7.bondcast.bonding.srtlaClient
import n7.bondcast.chat.impl.chatController
import n7.bondcast.chat.twitch.twitchChat
import n7.bondcast.donations.donationAlerts
import n7.bondcast.faces.FaceShader
import n7.bondcast.faces.play
import n7.bondcast.home.homeProbe
import n7.bondcast.home.homeRoute
import n7.bondcast.home.homeSearch
import n7.bondcast.logging.sessionLog
import n7.bondcast.memes.memeController
import n7.bondcast.memes.serverTalk
import n7.bondcast.memes.stage
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.FrameShaders
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.rewards.rewardDesk
import n7.bondcast.service.StreamService
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.steps.stepsCounter
import n7.bondcast.stream.LocalAccess
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.MemesOfStream
import n7.bondcast.stream.ServerTroubles
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamForeground
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.donationWords
import n7.bondcast.stream.messageSample
import n7.bondcast.telemetry.telemetry
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.thermalMonitor
import n7.bondcast.ui.DonationsPart
import n7.bondcast.voice.voice

internal class AppGraph(application: Application) {
    // пишем с самого старта: когда человек дойдёт до настроек и захочет пожаловаться,
    // системный буфер logcat уже прокрутится, а свой файл останется
    val sessionLog = sessionLog(application).apply { start() }
    val settingsRepository = SettingsRepository(application)

    // сервер сам называет свой новый домашний адрес — QR-код второй раз не нужен
    private val homeSearch = homeSearch { server, hosts ->
        CoroutineScope(Dispatchers.Default).launch { settingsRepository.saveHome(server, hosts) }
    }
    private val homeRoute = homeRoute(application, homeSearch)
    val thermalMonitor = thermalMonitor(application) { Log.i("Thermal", it) }
    val thermalMitigations = ThermalMitigations()
    val obsController = ObsController(settingsRepository, homeRoute)
    val overlayCompositor = overlayCompositor()
    private val faceShader = FaceShader(application)
    private val frameShaders = FrameShaders().apply { current = faceShader }

    /** Только для проверок с компьютера, см. [LaunchOverride]. */
    suspend fun tryFace(face: String) {
        val look = face.substringBefore(':')
        val parts = if (':' in face) face.substringAfter(':').split(',') else null
        var played = 0
        repeat(15) {
            if (played == 3) return
            runCatching { faceShader.play(look, everyone = false, parts) { Log.i("TryFace", "$look пошёл") } }
                .onSuccess { played++ }
                .onFailure { Log.i("TryFace", "$look: ${it.message}") }
            delay(1000)
        }
    }

    val stepsCounter = stepsCounter(application)
    val stepsOverlay = StepsOverlay()
    val twitchChat = twitchChat(application)
    val chatController = chatController(listOf(twitchChat.source), settingsRepository)
    val telemetry = telemetry(application, settingsRepository, thermalMonitor, homeRoute)

    // живёт, пока жив процесс: закрывать его вместе с экраном нельзя — человек вернётся, а «В эфир» уже не сработает
    val streamController =
        StreamController(
            application,
            settingsRepository,
            srtlaClient(application, homeSearch),
            thermalMitigations,
            object : StreamForeground {
                override fun start() = StreamService.start(application)
                override fun stop() = StreamService.stop(application)
            },
            overlayCompositor,
            frameShaders,
            homeRoute,
            observer = telemetry,
        )
    val serverTroubles = ServerTroubles(
        streamController.phase,
        settingsRepository.settings,
        homeProbe(application, homeSearch),
        access = { if (application.mayUseLocalNetwork()) LocalAccess.GRANTED else LocalAccess.DENIED },
    )
    val linkWatch = LinkWatch(streamController)
    private val stage = stage(application)
    private val voice = voice(application, settingsRepository, homeRoute)
    private val messages = viewerMessages(stage, overlayCompositor, settingsRepository, voice, ::donationWords, ::messageSample)
    private val memeController = memeController(application, settingsRepository, homeRoute, overlayCompositor, stage, messages, faceStage(faceShader))
    val memes = MemesOfStream(
        memeController,
        rewardDesk(application, settingsRepository, homeRoute, twitchChat.rewards, memeController),
        twitchChat.rewards,
        streamController,
        settingsRepository,
    ).apply { start() }

    // идёт ли эфир, донаты узнают от мемов: очередь у них общая
    val donations = donationDesk(
        application,
        settingsRepository,
        overlayCompositor,
        stage,
        donationAlerts(application),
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
}

internal fun Context.appGraph(): AppGraph = (applicationContext as BondcastApp).graph
