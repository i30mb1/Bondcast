package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.settings.MissingDestination
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.ui.street.ChipShape
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.streetChip
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.upper
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Что случилось и что сделать. */
internal val ServerTrouble.words: Pair<StringResource, StringResource>
    get() = when (this) {
        ServerTrouble.NO_LOCAL_ACCESS -> Res.string.stream_trouble_access_title to Res.string.stream_trouble_access_text
        ServerTrouble.PASSWORD_CHANGED -> Res.string.stream_trouble_password_title to Res.string.stream_trouble_password_text
        ServerTrouble.REFUSES -> Res.string.stream_trouble_refuses_title to Res.string.stream_trouble_refuses_text
        ServerTrouble.NO_ANSWER -> Res.string.stream_trouble_silent_title to Res.string.stream_trouble_silent_text
        ServerTrouble.NO_ANSWER_OR_ACCESS -> Res.string.stream_trouble_silent_title to Res.string.stream_trouble_silent_access_text
    }

/** Почему эфир не выходит и что сделать. Без наклона, как у соседних наклеек: это читают, а не замечают. */
@Composable
internal fun ServerTroubleCard(trouble: ServerTrouble, modifier: Modifier = Modifier) {
    val (title, text) = trouble.words
    TroubleCard(stringResource(title), stringResource(text), modifier)
}

/** В эфир нажали, а идти ему некуда: подключаться пришлось бы вечно. */
@Composable
internal fun DestinationCard(missing: MissingDestination, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    val (title, text) = when (missing) {
        MissingDestination.SERVER -> Res.string.start_no_server_title to Res.string.start_no_server_text
        MissingDestination.TWITCH_KEY -> Res.string.start_no_twitch_title to Res.string.start_no_twitch_text
    }
    TroubleCard(stringResource(title), stringResource(text), modifier) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .heightIn(min = 48.dp)
                .streetClickable(ChipShape, onClick = onOpenSettings)
                .background(DiscordColors.plate)
                .padding(horizontal = 18.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(Res.string.start_open_settings).upper(), color = DiscordColors.textPrimary, style = streetChip)
        }
    }
}

@Composable
private fun TroubleCard(title: String, text: String, modifier: Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier = modifier
            .widthIn(max = 340.dp)
            .background(DiscordColors.sticker, StreetShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            // TalkBack прочитает сам: человек смотрит в кадр, а не на угол экрана
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(text, color = Color.Black, fontSize = 14.sp, lineHeight = 19.sp)
        action()
    }
}
