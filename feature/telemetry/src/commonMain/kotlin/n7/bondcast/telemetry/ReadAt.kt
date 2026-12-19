package n7.bondcast.telemetry

import kotlinx.io.files.Path

/**
 * До [maxBytes] байт файла с места [offset]. В kotlinx-io перемотки нет, а читать с начала ради
 * последних килобайт на длинном эфире — мегабайты каждые несколько секунд.
 */
internal expect fun Path.readAt(offset: Long, maxBytes: Int): ByteArray
