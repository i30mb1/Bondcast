package n7.bondcast.ui.street

import androidx.compose.runtime.Composable
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityIsVoiceOverRunning

public actual fun reduceMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()

@Composable
public actual fun screenReaderOn(): Boolean = UIAccessibilityIsVoiceOverRunning()
