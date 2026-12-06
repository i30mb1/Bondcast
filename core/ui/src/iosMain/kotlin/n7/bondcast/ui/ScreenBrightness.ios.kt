package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import platform.UIKit.UIScreen

/** На iOS яркость общесистемная: запоминаем ту, что была, и возвращаем при уходе с экрана. */
@Composable
public actual fun ScreenBrightness(brightness: Float?) {
    val original = remember { UIScreen.mainScreen.brightness }
    LaunchedEffect(brightness) {
        UIScreen.mainScreen.brightness = brightness?.toDouble() ?: original
    }
    DisposableEffect(Unit) {
        onDispose { UIScreen.mainScreen.brightness = original }
    }
}
