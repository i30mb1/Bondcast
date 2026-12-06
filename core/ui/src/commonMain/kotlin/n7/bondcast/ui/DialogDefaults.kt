package n7.bondcast.ui

import androidx.compose.ui.window.DialogProperties

/**
 * Диалог во весь экран без системных отступов: окно само рисует фон и сдвигается над клавиатурой
 * (imePadding). На Android — `decorFitsSystemWindows = false`, на iOS — без отступов платформы.
 */
public expect fun fullScreenDialogProperties(): DialogProperties
