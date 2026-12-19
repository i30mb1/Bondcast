package n7.bondcast.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.camera.generated.resources.*

@Composable
public fun CameraIcon(
    color: Color,
    modifier: Modifier = Modifier,
    // например, «сцена тёмная — включить ночной режим?»
    showBadge: Boolean = false,
    // меняется при переключении камеры — иконка делает переворот
    flipKey: Any? = null,
) {
    val flip = remember { Animatable(0f) }
    LaunchedEffect(flipKey) {
        flip.snapTo(0f)
        flip.animateTo(1f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
    }
    Box(
        modifier = modifier.size(22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(Res.drawable.cam),
            contentDescription = null,
            tint = color,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationY = flip.value * 360f
                    cameraDistance = 16f * density
                },
        )
        if (showBadge) {
            // выскакивает один раз и стоит: вечная пульсация перерисовывала бы весь экран эфира
            val pop = remember { Animatable(0f) }
            LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(8.dp)
                    .graphicsLayer {
                        scaleX = pop.value
                        scaleY = pop.value
                    }
                    .clip(CircleShape)
                    .background(DiscordColors.yellow),
            )
        }
    }
}
