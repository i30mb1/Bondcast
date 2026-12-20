package n7.srtla.abr

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Сколько просить у кодера с постоянным битрейтом (CBR), чтобы получить [targetKbps] автобитрейта, кбит/с.
 *
 * Прежний режим (VBR) в сложной сцене давал больше заданного: на прогулке 20.12.2026 — в 1,3 раза при 4500, а при 150 — в
 * двадцать. На хорошей сети этот перебор — качество, и терять его незачем, поэтому просим его сами. На остальных он забивал сеть:
 * там просим ровно столько, сколько решил автобитрейт.
 *
 * @param qualityExtra надбавка, которую разрешил автобитрейт, см. [AbrDecision.qualityExtra].
 * @param limitKbps предел, который человек задал сам: больше него у кодера не просим и ради качества.
 */
public fun encoderAskKbps(targetKbps: Int, qualityExtra: Double, limitKbps: Int = Int.MAX_VALUE): Int =
    min((targetKbps * (1 + qualityExtra)).roundToInt(), limitKbps)

/** Наибольшая надбавка на качество. Без автобитрейта решать некому, и она полная. */
public const val QUALITY_EXTRA_MAX: Double = 0.3
