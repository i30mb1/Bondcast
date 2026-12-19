package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.Res
import n7.bondcast.feature.stream.generated.resources.stream_trouble_access_text
import n7.bondcast.feature.stream.generated.resources.stream_trouble_access_title
import n7.bondcast.feature.stream.generated.resources.stream_trouble_password_text
import n7.bondcast.feature.stream.generated.resources.stream_trouble_password_title
import n7.bondcast.feature.stream.generated.resources.stream_trouble_refuses_text
import n7.bondcast.feature.stream.generated.resources.stream_trouble_refuses_title
import n7.bondcast.feature.stream.generated.resources.stream_trouble_silent_access_text
import n7.bondcast.feature.stream.generated.resources.stream_trouble_silent_text
import n7.bondcast.feature.stream.generated.resources.stream_trouble_silent_title
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.ui.street.SpringAppear
import n7.bondcast.ui.street.StreetShape
import org.jetbrains.compose.resources.stringResource

/** Почему эфир не выходит и что сделать. Без наклона, как у соседних наклеек: это читают, а не замечают. */
@Composable
internal fun ServerTroubleCard(trouble: ServerTrouble?, modifier: Modifier = Modifier) {
    val (title, text) = when (trouble) {
        null -> return
        ServerTrouble.NO_LOCAL_ACCESS -> Res.string.stream_trouble_access_title to Res.string.stream_trouble_access_text
        ServerTrouble.PASSWORD_CHANGED -> Res.string.stream_trouble_password_title to Res.string.stream_trouble_password_text
        ServerTrouble.REFUSES -> Res.string.stream_trouble_refuses_title to Res.string.stream_trouble_refuses_text
        ServerTrouble.NO_ANSWER -> Res.string.stream_trouble_silent_title to Res.string.stream_trouble_silent_text
        ServerTrouble.NO_ANSWER_OR_ACCESS -> Res.string.stream_trouble_silent_title to Res.string.stream_trouble_silent_access_text
    }
    SpringAppear(modifier = modifier) {
        Column(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .shadow(10.dp, StreetShape, clip = false)
                .clip(StreetShape)
                .background(DiscordColors.sticker)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                // TalkBack прочитает сам: человек смотрит в кадр, а не на угол экрана
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(title), color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(text), color = Color.Black, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}
