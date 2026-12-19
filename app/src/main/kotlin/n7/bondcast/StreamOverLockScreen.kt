package n7.bondcast

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase

/**
 * В эфире экран показывается и поверх блокировки: случайно нажал кнопку питания — включил и сразу
 * видишь стрим, без отпечатка и пароля. Вне эфира блокировка обычная; настройки в эфире закрыты,
 * так что чужому из приложения ничего не открыть. Сам экран не гаснет благодаря KeepScreenOn.
 */
@Composable
internal fun StreamOverLockScreen(controller: StreamController) {
    val activity = LocalContext.current as? Activity ?: return
    val phase by controller.phase.collectAsState()
    val live = phase != StreamPhase.Idle

    DisposableEffect(activity, live) {
        activity.setShowWhenLocked(live)
        onDispose { activity.setShowWhenLocked(false) }
    }
}
