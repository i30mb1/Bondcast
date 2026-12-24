package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.memes.LibraryFailure
import n7.bondcast.memes.LibraryState
import n7.bondcast.memes.MemeItem
import n7.bondcast.memes.MemesState
import n7.bondcast.rewards.OrderState
import n7.bondcast.rewards.RewardsState
import n7.bondcast.ui.MemePlaying
import n7.bondcast.ui.MemesLogin
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.StreetStepperRow
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Мемы за баллы: включить, громкость, что с библиотекой на телефоне и проба. Сами файлы добавляют в панели сервера. */
@Composable
internal fun MemesSection(
    state: MemesState,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    volume: Float,
    onVolume: (Float) -> Unit,
    onPlace: () -> Unit,
    login: MemesLogin,
    code: String?,
    loginFailed: Boolean,
    onLogin: () -> Unit,
    onAir: Boolean,
    onRefresh: (allowMetered: Boolean) -> Unit,
    onTry: (rewardId: String) -> Unit,
    onStop: () -> Unit,
    rewards: RewardsState,
    onRefund: (orderId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DiscordColors.plate, ChipShape)
            .padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StreetSwitchRow(
            label = stringResource(Res.string.memes_title),
            checked = enabled,
            onCheckedChange = onEnabled,
            leading = { MemesIcon(Color.White) },
        )
        if (!enabled) {
            Note(stringResource(Res.string.memes_off_hint))
            // мемы выключили, а баллы за прошлые вернуть можно
            RecentMemes(rewards, onRefund)
            return@Column
        }
        Login(login, code, loginFailed, onLogin)
        state.playing?.let { playing ->
            MemePlaying(playing, state.waiting, onStop, Modifier.fillMaxWidth().background(DiscordColors.panel, ChipShape))
        }
        Volume(volume, onVolume)
        StreetOutlineButton(stringResource(Res.string.memes_place), Modifier.fillMaxWidth(), onClick = onPlace)
        Library(state.library, onAir, onRefresh)
        if (state.dropped > 0) Note(stringResource(Res.string.memes_dropped, state.dropped))
        RecentMemes(rewards, onRefund)
        if (state.items.isNotEmpty()) TryOut(state.items, onTry)
    }
}

@Composable
private fun Login(login: MemesLogin, code: String?, failed: Boolean, onLogin: () -> Unit) {
    if (code != null) {
        Note(stringResource(Res.string.memes_login_code, code))
        StreetOutlineButton(stringResource(Res.string.memes_login_open), Modifier.fillMaxWidth(), onClick = onLogin)
        return
    }
    if (login == MemesLogin.READY) return
    val again = login == MemesLogin.NEEDS_LOGIN
    Note(
        stringResource(
            when {
                failed -> Res.string.memes_login_failed
                again -> Res.string.memes_login_again_hint
                else -> Res.string.memes_login_hint
            },
        ),
    )
    StreetOutlineButton(
        text = stringResource(if (again) Res.string.memes_login_again else Res.string.memes_login),
        modifier = Modifier.fillMaxWidth(),
        strong = true,
        onClick = onLogin,
    )
}

@Composable
private fun Volume(volume: Float, onVolume: (Float) -> Unit) {
    val step = (volume * VOLUME_STEPS).roundToInt()
    StreetStepperRow(
        label = stringResource(Res.string.memes_volume),
        value = "${step * 100 / VOLUME_STEPS}%",
        onLess = { onVolume((step - 1f) / VOLUME_STEPS) },
        onMore = { onVolume((step + 1f) / VOLUME_STEPS) },
        lessEnabled = step > 0,
        moreEnabled = step < VOLUME_STEPS,
    )
}

/** Во время эфира библиотека не качается, поэтому и кнопок тогда нет. */
@Composable
private fun Library(library: LibraryState, onAir: Boolean, onRefresh: (Boolean) -> Unit) {
    val text = when (library) {
        LibraryState.Empty -> stringResource(Res.string.memes_library_empty)
        is LibraryState.Ready -> stringResource(Res.string.memes_library_ready, library.count)
        is LibraryState.Loading ->
            if (library.total == 0) stringResource(Res.string.memes_library_asking) else stringResource(Res.string.memes_library_loading, library.done, library.total)

        is LibraryState.NeedsConsent -> stringResource(Res.string.memes_library_metered)
        is LibraryState.Failed -> stringResource(library.reason.text)
    }
    Note(text, if (library is LibraryState.Failed) DiscordColors.yellow else DiscordColors.textSecondary)
    when {
        onAir -> if (library !is LibraryState.Ready) Note(stringResource(Res.string.memes_library_on_air))
        library is LibraryState.Loading -> Unit
        library is LibraryState.NeedsConsent ->
            StreetOutlineButton(stringResource(Res.string.memes_download, bytes(library.bytes)), Modifier.fillMaxWidth()) { onRefresh(true) }

        else -> StreetOutlineButton(stringResource(Res.string.memes_refresh), Modifier.fillMaxWidth()) { onRefresh(false) }
    }
}

@Composable
private fun RecentMemes(rewards: RewardsState, onRefund: (String) -> Unit) {
    if (rewards.recent.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    Text(stringResource(Res.string.memes_recent), color = DiscordColors.textPrimary, style = streetBody, modifier = Modifier.semantics { heading() })
    for (meme in rewards.recent) {
        key(meme.orderId) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = listOf(meme.title, meme.userName).filter { it.isNotBlank() }.joinToString(" · "),
                        color = DiscordColors.textPrimary,
                        style = streetBody,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Note(stringResource(meme.state.text))
                }
                val queueUrl = rewards.queueUrl
                if (meme.canRefund) {
                    val spoken = stringResource(Res.string.memes_refund_spoken, meme.title, meme.userName)
                    StreetOutlineButton(stringResource(Res.string.memes_refund), Modifier.semantics { contentDescription = spoken }) { onRefund(meme.orderId) }
                } else if (!meme.isOurs && queueUrl != null) {
                    StreetOutlineButton(stringResource(Res.string.memes_twitch_queue)) { runCatching { uriHandler.openUri(queueUrl) } }
                }
            }
        }
    }
}

private val OrderState.text: StringResource
    get() = when (this) {
        OrderState.WAITING -> Res.string.memes_order_waiting
        OrderState.PLAYED -> Res.string.memes_order_played
        OrderState.FAILED -> Res.string.memes_order_failed
        OrderState.REFUNDING -> Res.string.memes_order_refunding
        OrderState.REFUNDED -> Res.string.memes_order_refunded
        OrderState.CLOSED -> Res.string.memes_order_closed
    }

/** Список свёрнут: мемов бывают десятки, а проверяют их редко. */
@Composable
private fun TryOut(items: List<MemeItem>, onTry: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    StreetOutlineButton(stringResource(if (open) Res.string.memes_try_hide else Res.string.memes_try), Modifier.fillMaxWidth()) { open = !open }
    if (!open) return
    Column {
        for (item in items) {
            key(item.rewardId) {
                val spoken = stringResource(Res.string.memes_try_spoken, item.title)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .streetClickable(StreetShape) { onTry(item.rewardId) }
                        .semantics(mergeDescendants = true) { contentDescription = spoken }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlayGlyph(DiscordColors.link)
                    Text(
                        text = item.title,
                        color = DiscordColors.textPrimary,
                        style = streetBody,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, color: Color = DiscordColors.textSecondary) {
    Text(text, color = color, style = streetBody)
}

private val LibraryFailure.text: StringResource
    get() = when (this) {
        LibraryFailure.NO_SERVER -> Res.string.memes_failed_no_server
        LibraryFailure.NO_ANSWER -> Res.string.memes_failed_no_answer
        LibraryFailure.WRONG_PASSWORD -> Res.string.memes_failed_password
        LibraryFailure.OLD_SERVER -> Res.string.memes_failed_old_server
        LibraryFailure.PANEL_OFF -> Res.string.memes_failed_panel_off
        LibraryFailure.NO_SPACE -> Res.string.memes_failed_no_space
        LibraryFailure.TOO_BIG -> Res.string.memes_failed_too_big
        LibraryFailure.BROKEN_FILE -> Res.string.memes_failed_broken
    }

@Composable
private fun PlayGlyph(color: Color) {
    Canvas(Modifier.size(14.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.15f, 0f)
            lineTo(size.width, size.height / 2)
            lineTo(size.width * 0.15f, size.height)
            close()
        }
        drawPath(path, color)
    }
}

/** Картинка со звуком: рамка, а в ней треугольник. */
@Composable
private fun MemesIcon(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val line = size.minDimension * 0.09f
        drawRoundRect(
            color = color,
            topLeft = Offset(line / 2, size.height * 0.14f),
            size = Size(size.width - line, size.height * 0.72f),
            cornerRadius = CornerRadius(size.width * 0.14f),
            style = Stroke(line),
        )
        val path = Path().apply {
            moveTo(size.width * 0.40f, size.height * 0.34f)
            lineTo(size.width * 0.68f, size.height * 0.50f)
            lineTo(size.width * 0.40f, size.height * 0.66f)
            close()
        }
        drawPath(path, color)
    }
}

private const val VOLUME_STEPS = 10
