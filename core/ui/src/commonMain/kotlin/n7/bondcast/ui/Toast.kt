package n7.bondcast.ui

import androidx.compose.runtime.Composable

/** Короткое всплывающее сообщение: Toast на Android, плашка поверх окна на iOS. */
@Composable
public expect fun rememberToast(): (String) -> Unit
