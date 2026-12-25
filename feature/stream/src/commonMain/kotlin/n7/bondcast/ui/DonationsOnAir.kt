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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import n7.bondcast.DiscordColors
import n7.bondcast.alerts.DonationDesk
import n7.bondcast.alerts.DonationDeskState
import n7.bondcast.alerts.DonationItem
import n7.bondcast.alerts.DonationsPanel
import n7.bondcast.donations.DonationsState
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.settings.StreamSettings
import n7.bondcast.stream.DonationLogin
import n7.bondcast.ui.components.DonationList
import n7.bondcast.ui.components.DonationsSection
import n7.bondcast.ui.components.nameInWords
import n7.bondcast.ui.components.textInWords
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource

/**
 * Донаты на экране эфира. Один на всё приложение: начатый вход не должен зависеть от экрана.
 *
 * @param panel раздел «Донаты» веб-панели; null — без него.
 */
public class DonationsPart(internal val desk: DonationDesk, internal val panel: DonationsPanel? = null) {
    internal val login = DonationLogin(desk)

    /** Донаты в этой сборке есть; пока приложение живо, не меняется. */
    internal val isAvailable = desk.state.value.isAvailable
}

/** Звать, пока приложение открыто, на любом экране: без эфира донаты играют и панель их видит, только пока на него смотрят. */
@Composable
public fun DonationsOnScreen(donations: DonationsPart) {
    LifecycleStartEffect(donations) {
        donations.desk.onScreen(true)
        donations.panel?.onScreen(true)
        onStopOrDispose {
            donations.desk.onScreen(false)
            donations.panel?.onScreen(false)
        }
    }
}

/** Что играет сейчас: тот же донат словами, карточку в кадре частично закрывают кнопки. Нет доната — нет и плашки. */
@Composable
internal fun DonationPlaque(desk: DonationDesk, modifier: Modifier = Modifier) {
    // список меняется чаще, чем то, что играет
    val (playing, waiting) = desk.state.collectPart { it.playing to it.waiting }.value
    if (playing != null) DonationPlaying(playing, waiting, desk::skip, modifier)
}

@Composable
private fun DonationPlaying(playing: DonationItem, waiting: Int, onSkip: () -> Unit, modifier: Modifier = Modifier) {
    val place = modifier
        .widthIn(max = 340.dp)
        .background(DiscordColors.panel.copy(alpha = 0.97f), ChipShape)
        .padding(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 6.dp)
    // при крупном шрифте кнопка сбоку не оставила бы места словам, а под ними ушла бы за край низкого экрана
    if (LocalDensity.current.fontScale > LARGE_FONT) {
        Column(place, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SkipButton(onSkip)
            DonationWords(playing, waiting)
        }
    } else {
        Row(place, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DonationWords(playing, waiting, Modifier.weight(1f, fill = false))
            SkipButton(onSkip)
        }
    }
}

@Composable
private fun DonationWords(playing: DonationItem, waiting: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = "${playing.nameInWords()} · ${playing.amount}",
            color = Color.White,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val text = playing.textInWords()
        if (text.isNotEmpty()) Text(text, color = DiscordColors.textSecondary, style = streetBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (waiting > 0) Text(stringResource(Res.string.memes_waiting, waiting), color = DiscordColors.textSecondary, style = streetBody)
    }
}

@Composable
private fun SkipButton(onSkip: () -> Unit) {
    val spoken = stringResource(Res.string.donations_skip_spoken)
    StreetOutlineButton(stringResource(Res.string.donations_skip), Modifier.semantics { contentDescription = spoken }, onClick = onSkip)
}

/** Карточка донатов в окне «На кадре». @param hasCommon громкость и место показать здесь: в карточке мемов их сейчас нет. */
@Composable
internal fun DonationsPanelHost(
    donations: DonationsPart,
    settings: StreamSettings,
    onUpdateSettings: (StreamSettings) -> Unit,
    hasCommon: Boolean,
    onPlace: () -> Unit,
    onList: () -> Unit,
) {
    // карточке важен только вход, а не каждый донат
    val (login, hasDonations) = donations.desk.state.collectPart { it.login to it.recent.isNotEmpty() }.value
    val failed by donations.login.isFailed.collectAsState()
    val browser = rememberLoginBrowser()
    DonationsSection(
        login = login,
        loginFailed = failed,
        onLogin = { donations.login.start(browser) },
        enabled = settings.donationsEnabled,
        onEnabled = { onUpdateSettings(settings.copy(donationsEnabled = it)) },
        voice = settings.donationsVoice,
        onVoice = { onUpdateSettings(settings.copy(donationsVoice = it)) },
        volume = settings.memesVolume.takeIf { hasCommon },
        onVolume = { onUpdateSettings(settings.copy(memesVolume = it)) },
        onPlace = onPlace.takeIf { hasCommon },
        hasDonations = hasDonations,
        onList = onList,
    )
}

/** Страница «Список» в том же окне: «назад» возвращает к «На кадре», крестик закрывает всё. */
@Composable
internal fun DonationsPageHost(desk: DonationDesk, onBack: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onBack)
    val (login, recent) = desk.state.collectPart { it.login to it.recent }.value
    StreetPanelScaffold(stringResource(Res.string.donations_title), onClose, scrollable = false, onBack = onBack) {
        val logout = {
            desk.logout()
            onBack()
        }
        DonationList(recent, desk::replay, desk::skip, logout.takeIf { login != DonationsState.LOGGED_OUT }, Modifier.weight(1f, fill = false))
    }
}

/** Только то, что нужно этому месту экрана: остальное меняется чаще. */
@Composable
private fun <T> StateFlow<DonationDeskState>.collectPart(part: (DonationDeskState) -> T): State<T> {
    val changes = remember(this) { map(part).distinctUntilChanged() }
    return changes.collectAsState(remember(this) { part(value) })
}

private const val LARGE_FONT = 1.3f
