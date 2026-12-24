package n7.bondcast.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.memes.LibraryFailure
import n7.bondcast.memes.LibraryState
import n7.bondcast.memes.MemeItem
import n7.bondcast.memes.MemesState
import n7.bondcast.rewards.OrderState
import n7.bondcast.rewards.RecentMeme
import n7.bondcast.rewards.RewardsState
import n7.bondcast.ui.MemePlaying
import n7.bondcast.ui.MemesLogin
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetNavRow
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.StreetStepperRow
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Страницы мемов внутри окна «На кадре». */
internal enum class MemesPage { ORDERS, MINE }

/** Мемы за баллы: включить, громкость и место, остальное — на своих страницах. Сами файлы добавляют в панели сервера. */
@Composable
internal fun MemesSection(
    state: MemesState,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    volume: Float,
    onVolume: (Float) -> Unit,
    onPlace: () -> Unit,
    onPage: (MemesPage) -> Unit,
    login: MemesLogin,
    code: String?,
    loginFailed: Boolean,
    onLogin: () -> Unit,
    onAir: Boolean,
    onRefresh: (allowMetered: Boolean) -> Unit,
    onStop: () -> Unit,
    hasOrders: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(horizontal = 12.dp, vertical = 2.dp)) {
        StreetSwitchRow(
            label = stringResource(Res.string.memes_title),
            checked = enabled,
            onCheckedChange = onEnabled,
            leading = { MemesIcon(Color.White) },
        )
        if (enabled) {
            Login(login, code, loginFailed, onLogin)
            state.playing?.let { playing ->
                MemePlaying(playing, state.waiting, onStop, Modifier.padding(vertical = 4.dp).fillMaxWidth().background(DiscordColors.panel, ChipShape))
            }
            Library(state.library, hasMemes = state.items.isNotEmpty(), onAir, onRefresh)
            if (state.dropped > 0) Note(stringResource(Res.string.memes_dropped, state.dropped))
            Volume(volume, onVolume)
        }
        // мемы выключили, а баллы за прошлые вернуть можно
        if (enabled || hasOrders) StreetNavRow(stringResource(Res.string.memes_orders)) { onPage(MemesPage.ORDERS) }
        if (!enabled) return@Column
        if (state.items.isNotEmpty()) StreetNavRow(stringResource(Res.string.memes_mine), value = "${state.items.size}") { onPage(MemesPage.MINE) }
        StreetNavRow(stringResource(Res.string.memes_place), onClick = onPlace)
    }
}

@Composable
private fun Login(login: MemesLogin, code: String?, failed: Boolean, onLogin: () -> Unit) {
    if (code != null) {
        Note(stringResource(Res.string.memes_login_code, code))
        StreetOutlineButton(stringResource(Res.string.memes_login_open), ButtonPlace, onClick = onLogin)
        return
    }
    if (login == MemesLogin.READY) return
    when {
        failed -> Note(stringResource(Res.string.memes_login_failed), DiscordColors.yellow)
        login == MemesLogin.NEEDS_LOGIN -> Note(stringResource(Res.string.memes_login_again_hint), DiscordColors.yellow)
    }
    StreetOutlineButton(stringResource(Res.string.memes_login), ButtonPlace, strong = true, onClick = onLogin)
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

/** Всё скачано — сказать нечего: новое телефон забирает сам. Во время эфира библиотека не качается, поэтому и кнопок тогда нет. */
@Composable
private fun Library(library: LibraryState, hasMemes: Boolean, onAir: Boolean, onRefresh: (Boolean) -> Unit) {
    // спросили кнопкой — видно, что ответа ещё ждём; сам телефон спрашивает молча
    var isAsked by remember { mutableStateOf(false) }
    when (library) {
        is LibraryState.Ready -> Unit
        // в эфире телефон и сам не знает, есть ли мемы на сервере
        LibraryState.Empty -> Note(stringResource(if (onAir) Res.string.memes_library_on_air else Res.string.memes_library_empty))
        is LibraryState.Loading -> when {
            library.total > 0 -> Note(stringResource(Res.string.memes_library_loading, library.done, library.total))
            isAsked || !hasMemes -> Note(stringResource(Res.string.memes_library_asking))
        }

        is LibraryState.NeedsConsent -> if (onAir) {
            Note(stringResource(Res.string.memes_library_on_air))
        } else {
            Note(stringResource(Res.string.memes_library_metered))
            StreetOutlineButton(stringResource(Res.string.memes_download, bytes(library.bytes)), ButtonPlace) { onRefresh(true) }
        }

        is LibraryState.Failed -> {
            Note(stringResource(library.reason.text), DiscordColors.yellow)
            if (!onAir) {
                StreetOutlineButton(stringResource(Res.string.memes_refresh), ButtonPlace) {
                    isAsked = true
                    onRefresh(false)
                }
            }
        }
    }
}

/** Кто что купил, новые сверху. Вернуть баллы можно, пока Twitch их не списал. */
@Composable
internal fun MemeOrders(rewards: RewardsState, onRefund: (orderId: String) -> Unit) {
    if (rewards.recent.isEmpty()) {
        Note(stringResource(Res.string.memes_orders_empty))
        return
    }
    PageCard {
        rewards.recent.forEachIndexed { index, meme ->
            key(meme.orderId) {
                if (index > 0) HorizontalDivider(color = DiscordColors.divider)
                MemeOrder(meme, rewards.queueUrl, onRefund)
            }
        }
    }
}

@Composable
private fun MemeOrder(meme: RecentMeme, queueUrl: String?, onRefund: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(meme.title, color = DiscordColors.textPrimary, style = streetBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val words = listOf(meme.userName, meme.fate?.let { stringResource(it) }.orEmpty()).filter { it.isNotBlank() }
            Text(words.joinToString(" · "), color = DiscordColors.textSecondary, style = streetBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (meme.canRefund) {
            val spoken = stringResource(Res.string.memes_refund_spoken, meme.title, meme.userName)
            StreetOutlineButton(stringResource(Res.string.memes_refund), Modifier.semantics { contentDescription = spoken }) { onRefund(meme.orderId) }
        } else if (!meme.isOurs && queueUrl != null) {
            StreetOutlineButton(stringResource(Res.string.memes_twitch_queue)) { runCatching { uriHandler.openUri(queueUrl) } }
        }
    }
}

/** Чем кончился заказ; null — сыграл, говорить не о чем. */
private val RecentMeme.fate: StringResource?
    get() = when (state) {
        OrderState.WAITING -> Res.string.memes_order_waiting
        OrderState.PLAYED -> null
        OrderState.FAILED -> Res.string.memes_order_failed
        OrderState.REFUNDING -> Res.string.memes_order_refunding
        OrderState.REFUNDED -> if (isAuto) Res.string.memes_order_missed else Res.string.memes_order_refunded
        OrderState.CLOSED -> Res.string.memes_order_closed
    }

/** Нажали на мем — он сыграл, нажали ещё раз — замолчал. */
@Composable
internal fun MyMemes(items: List<MemeItem>, playing: String?, onTry: (rewardId: String) -> Unit, onSkip: () -> Unit) {
    PageCard {
        for (item in items) {
            key(item.rewardId) {
                val isPlaying = item.title == playing
                val spoken = stringResource(if (isPlaying) Res.string.memes_stop_one_spoken else Res.string.memes_try_spoken, item.title)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .streetClickable(StreetShape) { if (isPlaying) onSkip() else onTry(item.rewardId) }
                        .clearAndSetSemantics {
                            contentDescription = spoken
                            role = Role.Button
                            onClick { if (isPlaying) onSkip() else onTry(item.rewardId); true }
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlayGlyph(isPlaying, DiscordColors.link)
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
private fun PageCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(DiscordColors.plate, ChipShape).padding(horizontal = 12.dp, vertical = 2.dp), content = content)
}

@Composable
private fun Note(text: String, color: Color = DiscordColors.textSecondary) {
    Text(text, color = color, style = streetBody, modifier = Modifier.padding(vertical = 4.dp))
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
private fun PlayGlyph(isPlaying: Boolean, color: Color) {
    Canvas(Modifier.size(14.dp)) {
        if (isPlaying) {
            drawRect(color)
            return@Canvas
        }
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

/** Кнопка во всю карточку. */
private val ButtonPlace = Modifier.fillMaxWidth().padding(vertical = 4.dp)

private const val VOLUME_STEPS = 10
