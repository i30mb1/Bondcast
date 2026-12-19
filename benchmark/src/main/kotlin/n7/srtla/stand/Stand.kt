package n7.srtla.stand

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.abrController
import java.io.File
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.system.exitProcess

private const val FPS = 24
private const val GOP = 48
private const val WARMUP_SEC = 5

/** Один линк весь поток не тянет, как и на улице: иначе планировщик отдаёт почти всё быстрому. */
private val half = { _: Double -> 3_000 }
private val fast = LinkSpec("a", delayMs = 25, kbps = half)

/** Первые секунды — разгон, поэтому все события начинаются после 12-й. */
private val scenarios: Map<String, List<LinkSpec>> = mapOf(
    "single" to listOf(LinkSpec("a", 25, kbps = { 8_000 })),
    "equal" to listOf(fast, LinkSpec("b", 25, kbps = half)),
    "d30" to listOf(fast, LinkSpec("b", 55, kbps = half)),
    "d80" to listOf(fast, LinkSpec("b", 105, kbps = half)),
    "jitter" to listOf(LinkSpec("a", 25, jitterMs = 30, kbps = half), LinkSpec("b", 40, jitterMs = 60, kbps = half)),
    "loss" to listOf(fast, LinkSpec("b", 40, loss = 0.02, kbps = half)),
    "dead" to listOf(
        LinkSpec("a", 25, kbps = { 6_000 }),
        LinkSpec("b", 40, kbps = { 6_000 }, dead = { it in 12.0..22.0 }),
    ),
    "broken" to listOf(
        LinkSpec("a", 25, kbps = { 6_000 }),
        LinkSpec("b", 40, kbps = { 6_000 }, broken = { it in 12.0..22.0 }),
    ),
    // мелкая очередь в сети: залп ключевого кадра в неё не влезает. Ловит ошибку в INPUTBW
    "shallow" to listOf(LinkSpec("a", 25, queueMs = 60, kbps = half), LinkSpec("b", 40, queueMs = 60, kbps = half)),
    // слабая сеть с настоящими потерями, гонять с kbps=900: допуск перестановки в пакетах тут растягивается
    "weak" to listOf(LinkSpec("a", 25, kbps = { 700 }), LinkSpec("b", 105, loss = 0.02, kbps = { 700 })),
    "squeeze" to listOf(
        LinkSpec("a", 25, kbps = { if (it in 12.0..24.0) 750 else 3_500 }),
        LinkSpec("b", 40, kbps = { if (it in 12.0..24.0) 750 else 3_500 }),
    ),
)

private class Sent(val frame: Int)

fun main(args: Array<String>) {
    val opt = args.associate { it.substringBefore('=') to it.substringAfter('=') }
    val scenario = opt.getValue("scenario")
    val specs = requireNotNull(scenarios[scenario]) { "нет сценария $scenario: ${scenarios.keys}" }
    val seconds = opt["sec"]?.toInt() ?: 32
    val latency = opt["latency"]?.toInt() ?: 1_000
    val kbps = opt["kbps"]?.toInt() ?: 4_000
    val bwScale = opt["bw"] ?: "8"
    val abrOn = opt["abr"] == "1"

    val bond = Bond(specs, InetSocketAddress("127.0.0.1", 5_000)).also { it.start() }
    repeat(50) { if (!bond.established) Thread.sleep(100) }
    if (!bond.established) fail("бондинг не зарегистрировался")

    val received = File("/tmp/received.txt")
    val sender = ProcessBuilder(
        "standsrt", "send", "127.0.0.1", "${bond.localPort}", opt.getValue("pub"), "$latency", "$kbps", "$seconds", bwScale,
        opt["oh"] ?: "25", opt["lag"] ?: "0",
    ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val receiver = ProcessBuilder(
        "standsrt", "recv", "127.0.0.1", opt.getValue("playPort"), opt.getValue("play"), "120", received.path,
    ).redirectErrorStream(true).redirectOutput(File("/tmp/recv.log")).start()

    val abr = if (abrOn) abrController(appAbrConfig(kbps, latency)).apply { reset(kbps) } else null
    val sent = ArrayList<Sent>()
    val rates = ArrayList<Double>()
    val rtts = ArrayList<Double>()
    val commands = sender.outputStream.bufferedWriter()
    var statLines = 0
    sender.inputStream.bufferedReader().forEachLine { line ->
        val f = line.split(' ')
        if (f[0] == "P") {
            sent.add(Sent(f[2].toInt()))
        } else {
            rtts.add(f[1].toDouble())
            rates.add(f[8].toDouble())
            // приложение опрашивает статистику раз в секунду
            if (abr != null && statLines++ % STATS_PER_SECOND == 0) {
                val decision = abr.onSample(AbrSample(System.nanoTime(), f[5].toInt(), f[2].toInt()))
                if (decision.changed) runCatching { commands.write("b${decision.targetKbps}\n"); commands.flush() }
            }
        }
    }
    val code = sender.waitFor()
    if (!receiver.waitFor(3, TimeUnit.SECONDS)) receiver.destroy()
    bond.stop()
    if (code != 0 || !received.exists()) {
        println(File("/tmp/recv.log").readText())
        fail("отправитель завершился с кодом $code")
    }
    report(opt, scenario, specs, bond, sent, received, rates, rtts, seconds)
}

/** Те же числа, что собирает StreamController.buildAbr. */
private fun appAbrConfig(maxKbps: Int, latencyMs: Int) = AbrConfig(
    minKbps = 800,
    maxKbps = maxKbps,
    sndBufHighMs = (latencyMs / 2).coerceAtLeast(300),
    sndBufLowMs = (latencyMs / 5).coerceAtLeast(150),
    increaseStepKbps = max(500, maxKbps / 25),
)

private fun report(
    opt: Map<String, String>,
    scenario: String,
    specs: List<LinkSpec>,
    bond: Bond,
    sent: List<Sent>,
    received: File,
    rates: List<Double>,
    rtts: List<Double>,
    seconds: Int,
) {
    val delays = HashMap<Int, Double>()
    received.forEachLine { line ->
        val (seq, ns) = line.split(' ').takeIf { it.size == 2 } ?: return@forEachLine
        delays.putIfAbsent(seq.toInt(), ns.toLong() / 1e6)
    }
    val window = WARMUP_SEC * FPS until (seconds - 1) * FPS
    val inWindow = sent.indices.filter { sent[it].frame in window }
    val missing = inWindow.filter { it !in delays }
    val brokenFrames = missing.mapTo(sortedSetOf()) { sent[it].frame }
    // битый кадр портит картинку до следующего ключевого
    var damaged = 0
    var until = -1
    for (frame in window) {
        if (frame % GOP == 0) until = -1
        if (frame in brokenFrames) until = frame
        if (until >= 0) damaged++
    }
    val sorted = inWindow.mapNotNull { delays[it] }.sorted()
    if (sorted.isEmpty()) fail("зрителю не дошло ничего")
    val wasted = (bond.retransmitted - bond.reallyLost).coerceAtLeast(0)
    println(
        String.format(
            Locale.ROOT,
            "RESULT|%s|%s|%s|%s|%s|%.1f|%.1f|%.2f|%.1f|%.0f|%.0f|%.0f|%.0f|%s",
            opt["server"],
            scenario,
            opt["latency"] ?: "1000",
            if (opt["abr"] == "1") "abr" else "-",
            (opt["bw"] ?: "8") + (opt["oh"]?.let { "/oh$it" } ?: "") + (if (opt["lag"] == "1") "/lag" else ""),
            100.0 * bond.retransmitted / bond.originals.coerceAtLeast(1),
            100.0 * wasted / bond.originals.coerceAtLeast(1),
            100.0 * missing.size / inWindow.size,
            damaged.toDouble() / FPS,
            rates.drop(WARMUP_SEC * STATS_PER_SECOND).average(),
            rtts.drop(WARMUP_SEC * STATS_PER_SECOND).average(),
            sorted[sorted.size / 2],
            sorted[sorted.size * 99 / 100],
            if (specs.size > 1) bond.shares() else "100%",
        ),
    )
}

private const val STATS_PER_SECOND = 5

private fun fail(message: String): Nothing {
    println("FAIL $message")
    exitProcess(1)
}
