package n7.srtla.model

import n7.srtla.scheduler.WindowParams
import kotlin.test.assertTrue

/** Одни и те же сети без запаса и с ним. */
internal class ModelPair(val name: String, val before: List<ModelResult>, val after: List<ModelResult>) {
    fun mean(of: (ModelResult) -> Number) = before.map { of(it).toDouble() }.average() to after.map { of(it).toDouble() }.average()

    fun check(watched: Double = 0.95, missed: Double = 1.1) {
        val (wasKbps, nowKbps) = mean { it.watchedKbps }
        assertTrue(nowKbps >= wasKbps * watched, "$name: доходит $nowKbps кбит/с, было $wasKbps")
        val (wasMissed, nowMissed) = mean { it.missed }
        assertTrue(nowMissed <= wasMissed * missed + 10, "$name: не дошло $nowMissed пакетов, было $wasMissed")
        val (wasBuffer, nowBuffer) = mean { it.maxBufferMs }
        // без запаса битрейт бывает вдвое ниже — и буфер короче, поэтому допуск большой
        assertTrue(nowBuffer <= wasBuffer + 300, "$name: буфер до $nowBuffer мс, было $wasBuffer")
    }
}

internal fun compare(name: String, links: (seed: Int) -> List<LinkSpec>): ModelPair {
    fun runs(params: WindowParams) = (1..10).toList().parallelStream().map { seed -> BondModel(links(seed), params, seed).run() }.toList()
        .onEach { println("${if (params.reserve == null) "до   " else "после"} ${name.padEnd(30)} $it") }
    return ModelPair(name, runs(WindowParams(reserve = null)), runs(WindowParams()))
}

internal fun wifi(kbps: (Double) -> Double = { 20_000.0 }, jitterMs: Int = 3, dead: (Double) -> Boolean = { false }) =
    LinkSpec("wifi", delayMs = 3, jitterMs = jitterMs, kbps = kbps, dead = dead)

internal fun cell(delayMs: Int = 45, jitterMs: Int = 20, loss: Double = 0.001, kbps: (Double) -> Double) =
    LinkSpec("cell", delayMs = delayMs, jitterMs = jitterMs, loss = loss, kbps = kbps)
