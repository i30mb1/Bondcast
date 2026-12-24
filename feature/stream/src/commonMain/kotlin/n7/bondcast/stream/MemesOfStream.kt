package n7.bondcast.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.RewardInfo
import n7.bondcast.memes.memeServer
import n7.bondcast.rewards.RewardDesk
import n7.bondcast.settings.SettingsRepository

/**
 * Мемы, связанные с Twitch и эфиром, — одинаково на Android и iPhone.
 *
 * Сами мемы не знают ни о том, ни о другом. Заказы и состояние эфира приносит им [desk], список наград — этот класс. Об эфире
 * через мемы узнают и донаты: очередь у них общая.
 *
 * @param cameraAway камеры в эфире нет, идёт только звук: так бывает со свёрнутым приложением на iPhone.
 */
public class MemesOfStream(
    public val controller: MemeController,
    public val desk: RewardDesk,
    internal val twitch: TwitchRewards,
    private val stream: StreamController,
    private val settings: SettingsRepository,
    private val cameraAway: Flow<Boolean> = flowOf(false),
) {
    /** Один раз, на старте приложения. */
    public fun start() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        desk.start()
        scope.launch { twitch.rewards.collect { all -> controller.rewards(all?.map { it.forMemes() }) } }
        scope.launch { stream.memesAir(cameraAway).collect { desk.air(it.state, it.unseenMs) } }
        scope.launch {
            // без мемов соединение с Twitch нужно только панели: награды она меняет через телефон
            settings.settings.first { it.memesEnabled || it.memeServer() != null }
            twitch.start()
        }
    }

    /** Награды могли поменять на сайте, а мемы — в панели: спрашиваем и то и другое. */
    public fun refresh(allowMetered: Boolean = false) {
        twitch.refresh()
        controller.refresh(allowMetered)
    }
}

private fun TwitchReward.forMemes() = RewardInfo(id, title, cost, enabled)
