package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import n7.bondcast.DiscordColors
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatRole
import n7.bondcast.chat.MessageFragment

/**
 * Чат поверх кадра: новые сообщения снизу, старые уходят вверх.
 *
 * Не LazyColumn: список перехватывал касания на всей своей полосе, даже с выключенной прокруткой, и рамку шагов под ним было
 * не ухватить. А главное — плавный сдвиг на каждое сообщение рисовал экран почти без остановки: при двух сообщениях в
 * секунду 48 кадров в секунду. Здесь одно сообщение — один кадр: остальные строки не меняются, их только ставят выше.
 */
@Composable
public fun ChatOverlay(
    messages: List<ChatEvent.Message>,
    showNicknames: Boolean,
    showBadges: Boolean,
    fontSizeSp: Int,
    opacityPercent: Int,
    fadeTopEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            // эксперт хранит до двухсот сообщений, а на кадр влезает полтора десятка: остальные не создаём
            messages.takeLast(MAX_ON_FRAME).forEach { message ->
                key(message.id) { ChatMessageRow(message, showNicknames, showBadges, fontSizeSp, opacityPercent) }
            }
        },
    ) { measurables, constraints ->
        val gap = GAP.roundToPx()
        val height = constraints.maxHeight
        val line = Constraints(maxWidth = constraints.maxWidth)
        val shown = ArrayList<Pair<Placeable, Int>>()
        var top = height
        for (measurable in measurables.asReversed()) {
            val row = measurable.measure(line)
            // обрезанная строка сверху не читается; единственное сообщение показываем каким есть
            if (shown.isNotEmpty() && top - row.height < 0) break
            top -= row.height
            shown += row to top
            top -= gap
            if (top <= 0) break
        }
        layout(constraints.maxWidth, height) {
            for ((row, y) in shown) {
                if (!fadeTopEnabled) {
                    row.placeRelative(0, y)
                } else {
                    val center = (y + row.height / 2f) / (height / 2f)
                    row.placeRelativeWithLayer(0, y) { alpha = center.coerceIn(FADE_MIN_ALPHA, 1f) }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatEvent.Message,
    showNicknames: Boolean,
    showBadges: Boolean,
    fontSizeSp: Int,
    opacityPercent: Int,
) {
    // у каждой строки свой список: сеть вернулась — в новых сообщениях картинки снова пробуем загрузить
    var broken by remember(message) { mutableStateOf(emptySet<String>()) }
    val line = remember(message, showNicknames, showBadges, broken) {
        chatLine(message, showNicknames, showBadges, broken) { url -> broken = broken + url }
    }
    Text(
        text = line.text,
        inlineContent = line.images,
        modifier = Modifier
            .background(DiscordColors.background.copy(alpha = opacityPercent.coerceIn(0, 100) / 100f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        color = Color.White,
        style = TextStyle(
            fontSize = fontSizeSp.sp,
            lineHeight = 1.3.em,
            // на плотной подложке буквы и так видны, тень нужна только поверх самой картинки
            shadow = if (opacityPercent < SHADOW_BELOW_PERCENT) Shadow(Color.Black, Offset(0f, 1f), blurRadius = 3f) else null,
        ),
    )
}

internal class ChatLine(val text: AnnotatedString, val images: Map<String, InlineTextContent>)

/** [broken] — адреса картинок, которые не загрузились: вместо них пишем словом, а не оставляем пустое место. */
internal fun chatLine(
    message: ChatEvent.Message,
    showNicknames: Boolean,
    showBadges: Boolean,
    broken: Set<String>,
    onBroken: (String) -> Unit,
): ChatLine {
    val images = HashMap<String, InlineTextContent>()
    val bold = SpanStyle(fontWeight = FontWeight.Bold)
    val text = buildAnnotatedString {
        if (showBadges) {
            var anyImage = false
            message.author.badges.forEach { badge ->
                val url = badge.imageUrl?.takeIf { it !in broken } ?: return@forEach
                val key = "badge_${badge.setId}_${badge.version}"
                images[key] = badgeInline(url, badge.setId, onBroken)
                appendInlineContent(key, badge.setId)
                append(" ")
                anyImage = true
            }
            // картинок нет (не загрузились или не вошли в Twitch) — словом
            if (!anyImage) message.author.primaryRole?.let { role -> withStyle(bold) { append("[${roleTag(role)}] ") } }
        }
        if (showNicknames) {
            withStyle(bold.copy(color = message.author.color?.let { Color(it) } ?: DiscordColors.link)) {
                append(message.author.displayName)
            }
            // действие /me — продолжение ника, как на Twitch: «Ник машет рукой» курсивом
            append(if (message.action) " " else ": ")
        }
        withStyle(if (message.action) SpanStyle(fontStyle = FontStyle.Italic) else SpanStyle()) {
            message.fragments.forEach { fragment ->
                when (fragment) {
                    is MessageFragment.Emote -> {
                        val url = fragment.imageUrl?.takeIf { it !in broken }
                        if (url != null) {
                            images[fragment.id] = emoteInline(url, fragment.name, onBroken)
                            appendInlineContent(fragment.id, fragment.name)
                        } else {
                            append(fragment.name)
                        }
                    }
                    is MessageFragment.Mention -> withStyle(bold) { append("@${fragment.name}") }
                    is MessageFragment.Text -> append(fragment.rawText)
                }
            }
        }
    }
    return ChatLine(text, images)
}

private val GAP = 4.dp

/** С запасом: самым мелким шрифтом в полосу чата влезает 15 однострочных сообщений. */
private const val MAX_ON_FRAME = 30

// ниже неё сообщения не гаснут совсем — остаются читаемыми у самого верха
private const val FADE_MIN_ALPHA = 0.15f
private const val SHADOW_BELOW_PERCENT = 60

// эмоут как inline-картинка размером ~1.5 строки, тянется Coil'ом с CDN Twitch
private fun emoteInline(url: String, name: String, onBroken: (String) -> Unit): InlineTextContent = InlineTextContent(
    Placeholder(width = 1.6.em, height = 1.6.em, placeholderVerticalAlign = PlaceholderVerticalAlign.Center),
) {
    AsyncImage(model = url, contentDescription = name, modifier = Modifier.fillMaxSize(), onError = { onBroken(url) })
}

// значок перед ником — маленькая квадратная картинка
private fun badgeInline(url: String, alt: String, onBroken: (String) -> Unit): InlineTextContent = InlineTextContent(
    Placeholder(width = 1.3.em, height = 1.3.em, placeholderVerticalAlign = PlaceholderVerticalAlign.Center),
) {
    AsyncImage(model = url, contentDescription = alt, modifier = Modifier.fillMaxSize(), onError = { onBroken(url) })
}

private fun roleTag(role: ChatRole): String = when (role) {
    ChatRole.OWNER -> "BC"
    ChatRole.MODERATOR -> "MOD"
    ChatRole.STAFF -> "STAFF"
    ChatRole.FOUNDER -> "FND"
    ChatRole.VIP -> "VIP"
    ChatRole.OG -> "OG"
    ChatRole.SUBSCRIBER -> "SUB"
    ChatRole.VERIFIED -> "✓"
}
