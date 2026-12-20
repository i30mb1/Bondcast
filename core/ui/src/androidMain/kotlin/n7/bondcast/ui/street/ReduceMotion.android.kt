package n7.bondcast.ui.street

import android.animation.ValueAnimator
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

public actual fun reduceMotion(): Boolean = !ValueAnimator.areAnimatorsEnabled()

@Composable
public actual fun screenReaderOn(): Boolean =
    LocalContext.current.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
