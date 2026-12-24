package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.ViewerPicture
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.streetButton
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.streetLabel
import n7.bondcast.ui.street.upper
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** Наклейка на кадре: в эфире ли мы, сколько уже и кто смотрит. Больше на кадре постоянного ничего нет. */
@Composable
internal fun StickerBadge(
    phase: StreamPhase,
    reconnecting: Boolean,
    /** Эфир в этот раз уже выходил: до этого переподключать нечего. */
    reached: Boolean,
    /** Начало эфира. Обрывы его не сдвигают, и цифры идут дальше и во время переподключения. */
    airSinceEpochMs: Long?,
    picture: ViewerPicture?,
    viewerCount: Int?,
    onViewersClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (dot, label) = when {
        phase == StreamPhase.Idle -> DiscordColors.disabled to stringResource(Res.string.stream_status_offline)
        phase is StreamPhase.Live -> DiscordColors.live to stringResource(Res.string.stream_status_live)
        reached && (phase is StreamPhase.Retrying || reconnecting) -> DiscordColors.live to stringResource(Res.string.stream_status_reconnecting)
        else -> DiscordColors.yellow to stringResource(Res.string.stream_status_connecting)
    }
    val seen = picture?.let { stringResource(Res.string.picture_spoken, stringResource(it.word)) }
    Column(
        modifier = modifier
            .graphicsLayer { rotationZ = -1.5f }
            .then(if (viewerCount != null) Modifier.streetClickable(StreetShape, onClick = onViewersClick) else Modifier)
            .background(DiscordColors.sticker, StreetShape)
            // полоска — по ширине надписи, а не экрана
            .width(IntrinsicSize.Max)
            .padding(start = 12.dp, end = 18.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        // в обрыве надпись длинная, а сколько людей смотрит, всё равно уже неизвестно: на узком экране место отдаём времени
        StickerLine(dot, label, airSinceEpochMs, viewerCount.takeUnless { airSinceEpochMs != null && phase !is StreamPhase.Live })
        if (picture != null) {
            PictureBar(
                picture,
                height = 4.dp,
                unlit = Color.Black.copy(alpha = 0.16f),
                modifier = Modifier.fillMaxWidth().semantics { if (seen != null) contentDescription = seen },
            )
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun StickerLine(dot: Color, label: String, airSinceEpochMs: Long?, viewerCount: Int?) {
    Row(
        modifier = Modifier.heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        StickerText(label.upper())
        if (airSinceEpochMs != null) LiveTimer(airSinceEpochMs)
        if (viewerCount != null) {
            val spoken = pluralizeViewers(viewerCount)
            Row(
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ViewersIcon(color = Color.Black, modifier = Modifier.size(15.dp))
                StickerText(viewerCount.toString())
            }
        }
    }
}

/** Единственное, что на экране эфира меняется само, — раз в секунду и только эти цифры. */
@Composable
private fun LiveTimer(sinceEpochMs: Long) {
    var elapsed by remember(sinceEpochMs) { mutableLongStateOf(secondsSince(sinceEpochMs)) }
    LaunchedEffect(sinceEpochMs) {
        while (true) {
            // до начала следующей секунды, а не просто секунду: иначе цифра изредка перескакивала бы через одну
            delay(1_000 - (nowMs() - sinceEpochMs).mod(1_000L))
            elapsed = secondsSince(sinceEpochMs)
        }
    }
    fun Long.two(): String = toString().padStart(2, '0')
    StickerText("${(elapsed / 3600).two()}:${(elapsed % 3600 / 60).two()}:${(elapsed % 60).two()}", stickerDigits)
}

private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

private fun secondsSince(epochMs: Long): Long = ((nowMs() - epochMs) / 1000).coerceAtLeast(0)

@Composable
private fun StickerText(text: String, style: TextStyle = stickerStyle) {
    Text(text, color = Color.Black, style = style, maxLines = 1, softWrap = false)
}

private val stickerStyle = streetLabel.copy(fontSize = 13.sp)

/** Цифры одной ширины: наклейка не дёргается каждую секунду. */
private val stickerDigits = stickerStyle.copy(fontFeatureSettings = "tnum")

/** Синяя — начать; завершить — тёмная, чтобы не нажать её по привычке. */
@Composable
internal fun GoLiveButton(streaming: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .streetClickable(GoLiveShape, onClick = onClick)
            .background(if (streaming) DiscordColors.plate else DiscordColors.accent)
            .border(2.dp, if (streaming) DiscordColors.iconBorder else DiscordColors.accent, GoLiveShape)
            .padding(horizontal = 42.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(if (streaming) Res.string.stream_golive_stop else Res.string.stream_golive_start).upper(),
            color = if (streaming) DiscordColors.textPrimary else DiscordColors.onAccent,
            style = streetButton,
            maxLines = 1,
        )
    }
}

private val GoLiveShape = RoundedCornerShape(10.dp)
