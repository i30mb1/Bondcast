package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/**
 * «Назад» для общего кода: системная кнопка и жест на Android, свайп от края на iOS.
 * Замена `androidx.activity.compose.BackHandler`, которого в общем коде нет.
 */
@Composable
public fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = onBack,
    )
}
