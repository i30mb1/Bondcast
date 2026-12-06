package n7.bondcast.ui

import androidx.compose.ui.window.DialogProperties

public actual fun fullScreenDialogProperties(): DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false, useSoftwareKeyboardInset = false)
