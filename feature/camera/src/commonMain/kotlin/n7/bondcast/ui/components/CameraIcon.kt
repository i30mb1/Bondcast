package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.camera.generated.resources.*
import org.jetbrains.compose.resources.painterResource

/** [showBadge] — точка «загляни сюда», например «темно, включить ночной режим?» */
@Composable
public fun CameraIcon(
    color: Color,
    modifier: Modifier = Modifier,
    showBadge: Boolean = false,
) {
    Box(modifier = modifier.size(22.dp)) {
        Icon(painter = painterResource(Res.drawable.cam), contentDescription = null, tint = color, modifier = Modifier.fillMaxSize())
        if (showBadge) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(8.dp)
                    .background(DiscordColors.yellow, CircleShape),
            )
        }
    }
}
