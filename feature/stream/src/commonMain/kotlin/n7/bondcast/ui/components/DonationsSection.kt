package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.alerts.DonationItem
import n7.bondcast.alerts.DonationStatus
import n7.bondcast.donations.DonationsState
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.shortMoment
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetNavRow
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.stringResource

/** Донаты: включить, войти, читать вслух. @param volume общая с мемами, как и [onPlace]; null — в карточке мемов. */
@Composable
internal fun DonationsSection(
    login: DonationsState,
    loginFailed: Boolean,
    onLogin: () -> Unit,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    voice: Boolean,
    onVoice: (Boolean) -> Unit,
    volume: Float?,
    onVolume: (Float) -> Unit,
    onPlace: (() -> Unit)?,
    hasDonations: Boolean,
    onList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLoggedIn = login == DonationsState.CONNECTING || login == DonationsState.LIVE
    Column(modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(horizontal = 12.dp, vertical = 2.dp)) {
        StreetSwitchRow(
            label = stringResource(Res.string.donations_title),
            checked = enabled,
            onCheckedChange = onEnabled,
            leading = { DonationsIcon(Color.White) },
        )
        if (enabled) {
            if (isLoggedIn) {
                if (login == DonationsState.CONNECTING) Note(stringResource(Res.string.donations_connecting))
                StreetSwitchRow(stringResource(Res.string.donations_voice), voice, onVoice)
                if (volume != null) Volume(volume, onVolume)
                if (onPlace != null) StreetNavRow(stringResource(Res.string.memes_place), onClick = onPlace)
            } else {
                val isAgain = login == DonationsState.NEEDS_LOGIN
                when {
                    loginFailed -> Note(stringResource(Res.string.twitch_login_failed), DiscordColors.yellow)
                    isAgain -> Note(stringResource(Res.string.donations_login_again), DiscordColors.yellow)
                }
                StreetOutlineButton(stringResource(Res.string.donations_login), ButtonPlace, strong = isAgain, onClick = onLogin)
            }
        }
        // прошлые донаты можно показать и без входа, и при выключенных
        if (hasDonations || enabled && isLoggedIn) StreetNavRow(stringResource(Res.string.donations_list), onClick = onList)
    }
}

/** Новые сверху. Нажали на донат — он сыграет ещё раз, нажали на играющий — замолчит. @param onLogout null — и так не вошли. */
@Composable
internal fun DonationList(
    donations: List<DonationItem>,
    onReplay: (id: Long) -> Unit,
    onSkip: () -> Unit,
    onLogout: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    // список держится за верхнюю строку: без этого новый донат вставал бы над ней, невидимый
    SideEffect(donations.firstOrNull()?.id) {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape),
        state = list,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
    ) {
        if (donations.isEmpty()) item(key = "empty") { Note(stringResource(Res.string.donations_empty)) }
        itemsIndexed(donations, key = { _, donation -> donation.id }, contentType = { _, _ -> "donation" }) { index, donation ->
            if (index > 0) HorizontalDivider(color = DiscordColors.divider)
            DonationRow(donation, onReplay, onSkip)
        }
        // в самом низу: нужен раз в год
        if (onLogout != null) {
            item(key = "logout") { LogoutButton(onLogout) }
        }
    }
}

/** В два касания: когда донатов мало, она вплотную к их строкам, а случайный выход терял бы донаты до нового входа. */
@Composable
private fun LogoutButton(onLogout: () -> Unit) {
    var isAsked by remember { mutableStateOf(false) }
    LaunchedEffect(isAsked) {
        if (!isAsked) return@LaunchedEffect
        delay(ASKED_MS)
        isAsked = false
    }
    val text = stringResource(if (isAsked) Res.string.donations_logout_again else Res.string.donations_logout)
    StreetOutlineButton(text, ButtonPlace, strong = isAsked) { if (isAsked) onLogout() else isAsked = true }
}

@Composable
private fun DonationRow(donation: DonationItem, onReplay: (Long) -> Unit, onSkip: () -> Unit) {
    val isPlaying = donation.status == DonationStatus.PLAYING
    val isWaiting = donation.status == DonationStatus.WAITING
    val action = stringResource(if (isPlaying) Res.string.donations_skip else Res.string.donations_replay)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            // ждущий сыграет и так
            .streetClickable(StreetShape, enabled = !isWaiting) { if (isPlaying) onSkip() else onReplay(donation.id) }
            .semantics { if (!isWaiting) onClick(action, null) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlayGlyph(isPlaying, if (isWaiting) DiscordColors.disabled else DiscordColors.link)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = buildAnnotatedString {
                        append(donation.nameInWords())
                        append(' ')
                        withStyle(SpanStyle(color = DiscordColors.yellow)) { append(donation.amount) }
                    },
                    color = DiscordColors.textPrimary,
                    style = streetBody,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Text(remember(donation.atMs) { shortMoment(donation.atMs) }, color = DiscordColors.textSecondary, style = streetBody)
            }
            val status = donation.status.inWords()
            Text(
                text = buildAnnotatedString {
                    append(donation.textInWords().ifEmpty { stringResource(Res.string.donations_no_text) })
                    if (status != null) {
                        append(" · ")
                        val color = if (donation.status == DonationStatus.NOT_SHOWN) DiscordColors.yellow else DiscordColors.textSecondary
                        withStyle(SpanStyle(color = color)) { append(status) }
                    }
                },
                color = DiscordColors.textSecondary,
                style = streetBody,
            )
        }
    }
}

@Composable
internal fun DonationItem.nameInWords(): String = name.ifEmpty { stringResource(Res.string.donation_anonymous) }

/** Пусто — зритель ничего не написал. */
@Composable
internal fun DonationItem.textInWords(): String = if (isVoice) stringResource(Res.string.donation_voice) else text

/** null — показан, говорить не о чем. */
@Composable
private fun DonationStatus.inWords(): String? = when (this) {
    DonationStatus.WAITING -> stringResource(Res.string.donations_waiting)
    DonationStatus.PLAYING, DonationStatus.SHOWN -> null
    DonationStatus.HEARD -> stringResource(Res.string.donations_heard)
    DonationStatus.NOT_SHOWN -> stringResource(Res.string.donations_not_shown)
}

/** Монета с рублём. Рисунок — на поле 24×24. */
@Composable
private fun DonationsIcon(color: Color) {
    val ruble = remember {
        Path().apply {
            moveTo(10f, 16.5f)
            lineTo(10f, 7.5f)
            lineTo(13f, 7.5f)
            arcTo(Rect(10.4f, 7.5f, 15.6f, 12.7f), startAngleDegrees = -90f, sweepAngleDegrees = 180f, forceMoveTo = false)
            lineTo(8.3f, 12.7f)
            moveTo(8.3f, 14.8f)
            lineTo(12.8f, 14.8f)
        }
    }
    Canvas(Modifier.size(22.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            val line = Stroke(2f, cap = StrokeCap.Round)
            drawCircle(color, radius = 9.5f, center = Offset(12f, 12f), style = line)
            drawPath(ruble, color, style = line)
        }
    }
}

private const val ASKED_MS = 4_000L
