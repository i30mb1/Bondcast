package n7.bondcast.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import n7.bondcast.chat.impl.ChatController
import n7.bondcast.settings.StreamSettings
import n7.bondcast.ui.components.ChatOverlay

/**
 * Чат на кадре: под наклейкой статуса и сбоку от кнопки эфира. На узком экране сбоку места нет — тогда над кнопкой.
 *
 * Сообщения собираем здесь: каждое новое касается только этого куска экрана.
 *
 * @param goLiveWidth ширина кнопки эфира; читается при раскладке, когда кнопка уже измерена
 */
@Composable
internal fun ChatOnAir(chat: ChatController, settings: StreamSettings, goLiveWidth: () -> Dp) {
    val messages by chat.messages.collectAsState()
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 16.dp, top = 66.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        val beside = (maxWidth + 16.dp - goLiveWidth()) / 2 - 16.dp - GAP
        val fits = beside >= MIN_WIDTH
        ChatOverlay(
            messages = messages,
            showNicknames = settings.chatShowNicknames,
            showBadges = settings.chatShowBadges,
            fontSizeSp = settings.chatFontSizeSp,
            opacityPercent = settings.chatOpacityPercent,
            fadeTopEnabled = settings.chatFadeTopEnabled,
            modifier = Modifier
                .padding(bottom = if (fits) 0.dp else ABOVE_BUTTON)
                // справа остаётся место под ряд кнопок
                .width((if (fits) beside else maxWidth - 64.dp).coerceAtMost(MAX_WIDTH))
                // выше не нужно: на стоящем телефоне чат закрыл бы всю картинку
                .heightIn(max = MAX_HEIGHT)
                .fillMaxHeight(),
        )
    }
}

/** Чат на связи. Отдельно от [ChatOnAir]: сообщения с экрана убирают на время, а переподключение их стёрло бы. */
@Composable
internal fun ChatConnected(chat: ChatController) {
    DisposableEffect(chat) {
        chat.setActive(true)
        onDispose { chat.setActive(false) }
    }
}

private val GAP = 12.dp
private val MIN_WIDTH = 240.dp
private val MAX_WIDTH = 352.dp
private val MAX_HEIGHT = 340.dp

/** Кнопка эфира, отступ под ней и зазор. */
private val ABOVE_BUTTON = 80.dp
