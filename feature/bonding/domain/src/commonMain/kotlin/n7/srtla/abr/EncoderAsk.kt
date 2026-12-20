package n7.srtla.abr

import kotlin.math.min

/**
 * Сколько просить у кодера с постоянным битрейтом (CBR), чтобы получить [targetKbps] автобитрейта, кбит/с.
 *
 * Прежний режим (VBR) в сложной сцене давал больше заданного: на прогулке 20.12.2026 — в 1,3 раза при 4500, а при 150 — в
 * двадцать. Наверху этот перебор — качество, и на хорошей сети терять его незачем, поэтому просим его сами. Внизу он душил
 * сеть: там просим ровно столько, сколько решил автобитрейт.
 *
 * @param limitKbps предел, который человек задал сам: больше него у кодера не просим и ради качества.
 */
public fun encoderAskKbps(targetKbps: Int, limitKbps: Int = Int.MAX_VALUE): Int {
    val good = (targetKbps - EXACT_KBPS).coerceIn(0, GOOD_KBPS - EXACT_KBPS) / (GOOD_KBPS - EXACT_KBPS).toDouble()
    return min((targetKbps * (1 + GOOD_EXTRA * good)).toInt(), limitKbps)
}

private const val EXACT_KBPS = 1_500
private const val GOOD_KBPS = 2_500
private const val GOOD_EXTRA = 0.3
