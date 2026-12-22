package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.NETWORK_ORDER
import n7.bondcast.stream.NetworkNotice
import n7.bondcast.stream.onlyWifi
import n7.bondcast.ui.NetworkIcon
import n7.bondcast.ui.listed
import n7.bondcast.ui.street.screenReaderOn
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.words
import n7.srtla.scheduler.Transport
import org.jetbrains.compose.resources.stringResource

/** Записка о сетях: сама появилась, сама ушла. Касание убирает её сразу. */
@Composable
internal fun NoticeCard(watch: LinkWatch, modifier: Modifier = Modifier) {
    val shown = watch.notice.collectAsState().value ?: return
    val accessibility = LocalAccessibilityManager.current
    val spoken = screenReaderOn()
    LaunchedEffect(shown) {
        val base = if (spoken) SPOKEN_MS else SHOWN_MS
        // кому нужно больше времени на чтение, тот задал его в настройках телефона
        val time = accessibility?.calculateRecommendedTimeoutMillis(base, containsText = true) ?: base
        // считаем от появления, а не от показа: вернулся из настроек — старую новость не рассказываем
        delay(time - shown.at.elapsedNow().inWholeMilliseconds)
        watch.dismiss(shown)
    }

    val notice = shown.notice
    val network: Transport
    val title: String
    val text: String
    when (notice) {
        is NetworkNotice.Working -> {
            network = NETWORK_ORDER.first { it in notice.networks }
            val many = notice.networks.size > 1
            if (onlyWifi(notice.networks)) {
                title = stringResource(Res.string.notice_only_wifi)
                text = stringResource(Res.string.notice_no_cellular)
            } else {
                title = stringResource(if (many) Res.string.notice_work_many else Res.string.notice_work_one, notice.networks.listed { it.inList })
                text = stringResource(if (many) Res.string.notice_backup else Res.string.notice_no_backup)
            }
        }

        is NetworkNotice.Lost -> {
            network = notice.network
            title = stringResource(if (network.words.feminine) Res.string.notice_lost_f else Res.string.notice_lost, stringResource(network.words.name))
            text = stringResource(Res.string.notice_goes_via, notice.others.listed { it.via })
        }

        is NetworkNotice.Back -> {
            network = notice.network
            title = stringResource(if (network.words.feminine) Res.string.notice_back_f else Res.string.notice_back, stringResource(network.words.name))
            text = stringResource(if (notice.others.isEmpty()) Res.string.notice_no_backup else Res.string.notice_backup)
        }

        is NetworkNotice.NoUse -> {
            network = notice.network
            title = stringResource(Res.string.notice_no_use, stringResource(network.words.name))
            text = stringResource(Res.string.notice_goes_via, notice.others.listed { it.via })
        }
    }
    val trouble = notice is NetworkNotice.Lost || notice is NetworkNotice.NoUse || notice is NetworkNotice.Working && onlyWifi(notice.networks)
    Row(
        modifier = modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .streetClickable(NoticeShape) { watch.dismiss(shown) }
            .background(DiscordColors.panel.copy(alpha = 0.97f))
            .padding(start = 14.dp, top = 11.dp, end = 14.dp, bottom = 12.dp)
            // TalkBack прочитает сам: человек смотрит в кадр, а не на угол экрана
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        NetworkIcon(network, if (trouble) DiscordColors.yellow else Color.White, Modifier.size(22.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            Text(text, color = DiscordColors.textSecondary, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

private val NoticeShape = RoundedCornerShape(8.dp)
private const val SHOWN_MS = 6_000L

/** На слух: пока очередь дойдёт до записки и её дочитают. */
private const val SPOKEN_MS = 20_000L
