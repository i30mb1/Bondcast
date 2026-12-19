package n7.bondcast

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamPhase

/**
 * Пока открыт экран эфира, телефон сам не гаснет. А в эфире экран показывается и поверх блокировки:
 * случайно нажал кнопку питания — включил и сразу видишь стрим, без отпечатка и пароля. Вне эфира
 * блокировка обычная; настройки в эфире закрыты, так что чужому из приложения ничего не открыть.
 */
@Composable
internal fun StreamScreenAwake(controller: StreamController) {
    val activity = LocalContext.current as? Activity ?: return
    val phase by controller.phase.collectAsState()
    val live = phase != StreamPhase.Idle

    DisposableEffect(activity) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(activity, live) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) activity.setShowWhenLocked(live)
        onDispose { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) activity.setShowWhenLocked(false) }
    }
}
