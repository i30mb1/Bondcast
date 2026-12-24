package n7.bondcast

import android.app.Application
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.bonding.srtlaClient
import n7.bondcast.chat.impl.chatController
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.twitchChat
import n7.bondcast.home.homeProbe
import n7.bondcast.home.homeRoute
import n7.bondcast.home.homeSearch
import n7.bondcast.logging.sessionLog
import n7.bondcast.memes.RewardInfo
import n7.bondcast.memes.memeController
import n7.bondcast.memes.memeServer
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.rewards.rewardDesk
import n7.bondcast.service.StreamService
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.steps.stepsCounter
import n7.bondcast.stream.LocalAccess
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.ServerTroubles
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamForeground
import n7.bondcast.stream.memesAir
import n7.bondcast.telemetry.telemetry
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.thermalMonitor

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
    val memes = memeController(application, settingsRepository, homeRoute, overlayCompositor)
    val rewardDesk = rewardDesk(application, settingsRepository, homeRoute, twitchChat.rewards, memes)

    init {
        connectMemes()
    }

    /** Награды могли поменять на сайте, а мемы — в панели: спрашиваем и то и другое. */
    fun refreshMemes(allowMetered: Boolean = false) {
        twitchChat.rewards.refresh()
        memes.refresh(allowMetered)
    }

    /** Мемы не знают ни о Twitch, ни об эфире. Заказы и состояние эфира приносит им [rewardDesk], список наград — мы. */
    private fun connectMemes() {
        val rewards = twitchChat.rewards
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        rewardDesk.start()
        scope.launch { rewards.rewards.collect { all -> memes.rewards(all?.map { it.forMemes() }) } }
        scope.launch { streamController.memesAir.collect(rewardDesk::air) }
        scope.launch {
            // без мемов соединение с Twitch нужно только панели: награды она меняет через телефон
            settingsRepository.settings.first { it.memesEnabled || it.memeServer() != null }
            rewards.start()
        }
    }
}

private fun TwitchReward.forMemes() = RewardInfo(id, title, cost, enabled)

internal fun Context.appGraph(): AppGraph = (applicationContext as BondcastApp).graph
