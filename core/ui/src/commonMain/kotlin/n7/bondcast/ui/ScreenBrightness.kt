package n7.bondcast.ui

import androidx.compose.runtime.Composable

/**
 * Яркость экрана, пока экран на виду: доля 0..1 или null — системная. При уходе с экрана
 * возвращается системная. Охлаждение в эфире: экран — заметная часть нагрева.
 */
@Composable
public expect fun ScreenBrightness(brightness: Float?)
