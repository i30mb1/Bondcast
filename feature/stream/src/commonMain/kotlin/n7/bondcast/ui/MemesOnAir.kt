package n7.bondcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.MemeOnAir
import n7.bondcast.rewards.RewardDesk
import n7.bondcast.settings.StreamSettings
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase
import n7.bondcast.ui.components.MemeOrders
import n7.bondcast.ui.components.MemesPage
import n7.bondcast.ui.components.MemesSection
import n7.bondcast.ui.components.MyMemes
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource

/** Что мешает зрителям заказывать мемы со стороны Twitch. */
public enum class MemesLogin { LOGGED_OUT, NEEDS_LOGIN, READY }

/**
 * Мемы на экране эфира.
 *
 * @param rewards заказы за баллы и возврат. @param code код, который сейчас надо подтвердить на сайте Twitch. @param loginFailed последний вход не удался.
 * @param onRefresh спросить заново и награды, и библиотеку; true — можно и по платной сети.
 */
public class MemesPart(
    public val controller: MemeController,
    public val rewards: RewardDesk,
    public val login: MemesLogin,
    public val code: String?,
    public val loginFailed: Boolean,
    public val onRefresh: (allowMetered: Boolean) -> Unit,
)

/** Что играет сейчас: чей это мем и как его оборвать. Нет мема — нет и плашки. */
@Composable
internal fun MemePlaque(memes: MemeController, modifier: Modifier = Modifier) {
    // загрузка библиотеки меняет состояние часто, а плашке важен только мем
    val shown by remember(memes) { memes.state.map { it.playing to it.waiting }.distinctUntilChanged() }.collectAsState(null)
    val (playing, waiting) = shown ?: return
    if (playing != null) MemePlaying(playing, waiting, memes::stop, modifier.background(DiscordColors.panel.copy(alpha = 0.97f), ChipShape))
}

@Composable
internal fun MemePlaying(playing: MemeOnAir, waiting: Int, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.widthIn(max = 340.dp).padding(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f, fill = false).padding(end = 12.dp)) {
            Text(
                text = listOf(playing.title, playing.userName).filter { it.isNotBlank() }.joinToString(" · "),
                color = Color.White,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (waiting > 0) Text(stringResource(Res.string.memes_waiting, waiting), color = DiscordColors.textSecondary, style = streetBody)
        }
        val spoken = stringResource(Res.string.memes_stop_spoken)
        StreetChip(
            text = stringResource(Res.string.memes_stop),
            selected = false,
            modifier = Modifier.widthIn(min = 72.dp).semantics { contentDescription = spoken },
            onClick = onStop,
        )
    }
}

/** Карточка мемов в окне «На кадре». */
@Composable
internal fun MemesPanelHost(
    memes: MemesPart,
    settings: StreamSettings,
    onUpdateSettings: (StreamSettings) -> Unit,
    controller: StreamController,
    onTwitchLogin: () -> Unit,
    onPage: (MemesPage) -> Unit,
    onPlace: () -> Unit,
) {
    val state by memes.controller.state.collectAsState()
    val rewards by memes.rewards.state.collectAsState()
    val phase by controller.phase.collectAsState()
    MemesSection(
        state = state,
        enabled = settings.memesEnabled,
        onEnabled = { onUpdateSettings(settings.copy(memesEnabled = it)) },
        volume = settings.memesVolume,
        onVolume = { onUpdateSettings(settings.copy(memesVolume = it)) },
        onPlace = onPlace,
        onPage = onPage,
        login = memes.login,
        code = memes.code,
        loginFailed = memes.loginFailed,
        onLogin = onTwitchLogin,
        onAir = phase != StreamPhase.Idle,
        onRefresh = memes.onRefresh,
        onStop = memes.controller::stop,
        hasOrders = rewards.recent.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Страница мемов в том же окне: «назад» возвращает к «На кадре», крестик закрывает всё. */
@Composable
internal fun MemesPageHost(memes: MemesPart, page: MemesPage, onBack: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onBack)
    val title = when (page) {
        MemesPage.ORDERS -> Res.string.memes_orders
        MemesPage.MINE -> Res.string.memes_mine
    }
    StreetPanelScaffold(stringResource(title), onClose, onBack = onBack) {
        when (page) {
            MemesPage.ORDERS -> {
                val rewards by memes.rewards.state.collectAsState()
                MemeOrders(rewards, memes.rewards::refund)
            }

            MemesPage.MINE -> {
                val state by memes.controller.state.collectAsState()
                MyMemes(state.items, state.playing?.title, memes.controller::tryOut, memes.controller::stop)
            }
        }
    }
}
