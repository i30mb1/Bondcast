package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Камера сканера: превью на весь экран и распознавание QR. Своя на каждой платформе —
 * CameraX + ML Kit на Android, AVFoundation на iOS; всё остальное на экране общее.
 *
 * @param onReady камера открылась; параметр — есть ли вспышка.
 * @param onFailed камеру не открыть; `busy` — её держит кто-то другой (а не нет разрешения).
 * @param onCode распознанный текст QR — на главном потоке, на каждый кадр с кодом.
 * @param visible показывать ли превью (при ошибке экран рисует свою заглушку).
 */
@Composable
internal expect fun QrCamera(
    torchOn: Boolean,
    onReady: (hasTorch: Boolean) -> Unit,
    onFailed: (busy: Boolean) -> Unit,
    onCode: (String) -> Unit,
    modifier: Modifier,
    visible: Boolean,
)
