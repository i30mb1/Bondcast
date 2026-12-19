package n7.bondcast.ui

import androidx.compose.runtime.Composable

/**
 * Пока [enabled] — экран не гаснет и телефон не блокируется. При уходе с экрана замок
 * возвращается системе.
 *
 * Нужно на весь эфир, а не только пока видно превью: превью выключают ради охлаждения
 * (и руками, и автоматикой нагрева), а блокировка в эфире рвёт стрим.
 */
@Composable
public expect fun KeepScreenOn(enabled: Boolean)
