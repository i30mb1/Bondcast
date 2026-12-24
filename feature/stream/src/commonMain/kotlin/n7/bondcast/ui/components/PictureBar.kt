package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.stream.ViewerPicture
import org.jetbrains.compose.resources.StringResource

/** Полоска из пяти делений: насколько хорошую картинку получают зрители. */
@Composable
internal fun PictureBar(picture: ViewerPicture, height: Dp, unlit: Color, modifier: Modifier = Modifier) {
    Row(modifier.height(height), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(ViewerPicture.GREAT.bars) { i ->
            Box(Modifier.weight(1f).fillMaxHeight().background(if (i < picture.bars) picture.color else unlit, BarShape))
        }
    }
}

internal val ViewerPicture.color: Color
    get() = when (this) {
        ViewerPicture.NONE, ViewerPicture.AWFUL, ViewerPicture.BLURRY -> DiscordColors.danger
        ViewerPicture.FAIR -> DiscordColors.yellow
        ViewerPicture.GOOD, ViewerPicture.GREAT -> DiscordColors.green
    }

internal val ViewerPicture.word: StringResource
    get() = when (this) {
        ViewerPicture.NONE -> Res.string.picture_none
        ViewerPicture.AWFUL -> Res.string.picture_awful
        ViewerPicture.BLURRY -> Res.string.picture_blurry
        ViewerPicture.FAIR -> Res.string.picture_fair
        ViewerPicture.GOOD -> Res.string.picture_good
        ViewerPicture.GREAT -> Res.string.picture_great
    }

private val BarShape = RoundedCornerShape(2.dp)
