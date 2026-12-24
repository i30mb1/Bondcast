package n7.bondcast.rewards

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.home.HomeRoute
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.ownDirectory
import n7.bondcast.memes.serverTalk
import n7.bondcast.settings.SettingsRepository
import okio.FileSystem

public fun rewardDesk(settings: SettingsRepository, homeRoute: HomeRoute, twitch: TwitchRewards, memes: MemeController): RewardDesk =
    RewardDeskWithLogging(
        RewardDeskImpl(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
            twitch = twitch,
            memes = memes,
            settings = settings.settings,
            // мимо резервных копий: на другом телефоне чужой журнал вернул бы баллы второй раз
            files = DeskFiles(FileSystem.SYSTEM, ownDirectory("rewards"), Dispatchers.IO),
            talk = PanelTalkWithLogging(PanelTalkImpl(serverTalk(homeRoute))),
            io = Dispatchers.IO,
        ),
    )
