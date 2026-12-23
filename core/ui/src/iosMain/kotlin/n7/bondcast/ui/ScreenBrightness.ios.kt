package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import platform.UIKit.UIScreen

@Composable
public actual fun ScreenBrightness(brightness: Float?) {
    val keeper = remember { BrightnessKeeper(read = { UIScreen.mainScreen.brightness }, write = { UIScreen.mainScreen.brightness = it }) }
    LaunchedEffect(brightness) { keeper.want(brightness) }
    LifecycleResumeEffect(keeper) {
        keeper.show()
        onPauseOrDispose { keeper.hide() }
    }
}
