package n7.srtla.stand

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.InputRate
import n7.srtla.abr.LinksSignal
import n7.srtla.abr.SendPace
import n7.srtla.abr.Sparing
import n7.srtla.abr.abrController
import n7.srtla.scheduler.WindowParams
import java.io.File
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.sin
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
    // ниже — сценарии для автобитрейта, гонять с abr=1
    "flat" to listOf(LinkSpec("a", 25, jitterMs = 40, kbps = half), LinkSpec("b", 60, jitterMs = 80, loss = 0.005, kbps = half)),
    // Wi-Fi ушёл, остался один медленный линк с большей задержкой: RTT вырос, но это не перегрузка
    "switch" to listOf(
        LinkSpec("a", 10, kbps = { 8_000 }, dead = { it >= 12.0 }),
        LinkSpec("b", 110, jitterMs = 40, kbps = { 3_000 }),
    ),
    // вышли из дома в том же соединении: после Wi-Fi с rtt 10 мс сотовая не должна казаться забитой, когда её затор прошёл
    "leave" to listOf(
        LinkSpec("wifi", 5, jitterMs = 5, kbps = { 20_000 }, dead = { it >= 12.0 }),
        LinkSpec("cell", 45, jitterMs = 15, queueMs = 60_000, kbps = { if (it in 12.0..20.0) 300 else 3_000 }, dead = { it < 10.0 }),
    ),
    // сота на ходу: скорость плавно гуляет от 1 до 3 Мбит/с на линк
    "walk" to listOf(
        LinkSpec("a", 30, jitterMs = 40, loss = 0.003, kbps = { (2_000 + 1_000 * sin(it / 2.5)).toInt() }),
        LinkSpec("b", 50, jitterMs = 60, loss = 0.003, kbps = { (2_000 + 1_000 * sin(it / 4.0 + 1)).toInt() }),
    ),
    // как дома: почти всё несёт быстрый Wi-Fi, и сужаются оба. RTT соединения очереди в Wi-Fi не видит
    "lopsided" to listOf(
        LinkSpec("a", 6, kbps = { if (it in 12.0..24.0) 750 else 4_000 }),
        LinkSpec("b", 45, jitterMs = 40, loss = 0.003, kbps = { if (it in 12.0..24.0) 750 else 4_000 }),
    ),
    // как в настоящих эфирах: Wi-Fi чист, а сотовая еле дышит и копит секунды
    "slowcell" to listOf(LinkSpec("wifi", 5, jitterMs = 5, kbps = { 20_000 }), LinkSpec("cell", 45, jitterMs = 20, queueMs = 8_000, kbps = { 50 })),
    "slowcell300" to listOf(LinkSpec("wifi", 5, jitterMs = 5, kbps = { 20_000 }), LinkSpec("cell", 45, jitterMs = 20, queueMs = 8_000, kbps = { 300 })),
    // запасная обязана подхватить поток, когда Wi-Fi умер: до 12-й секунды сотовая стояла, потом ожила
    "rescue" to listOf(
        LinkSpec("wifi", 5, jitterMs = 5, kbps = { 20_000 }, dead = { it >= 16.0 }),
        LinkSpec("cell", 45, jitterMs = 20, queueMs = 8_000, kbps = { if (it < 10) 60 else 3_000 }),
    ),
    // главная сама сотовая и дрожит без всякой очереди: отставшую это выручать не должно
    "jittercell" to listOf(LinkSpec("main", 30, jitterMs = 100, loss = 0.003, kbps = { 8_000 }), LinkSpec("cell", 45, jitterMs = 20, queueMs = 8_000, kbps = { 50 })),
    // сети меняются местами каждые 7 с: та, что стояла в запасе, снова быстрая, а главная сузилась
    "jitteralone" to listOf(LinkSpec("main", 30, jitterMs = 100, loss = 0.003, kbps = { 8_000 })),
    "swap" to listOf(
        LinkSpec("wifi", 5, jitterMs = 5, queueMs = 8_000, kbps = { if ((it / 7).toInt() % 2 == 0) 20_000 else 250 }),
        LinkSpec("cell", 45, jitterMs = 20, queueMs = 8_000, kbps = { if ((it / 7).toInt() % 2 == 0) 250 else 5_000 }),
    ),
    // сеть свободна, но раз в пару секунд замирает примерно на 150 мс
    "spikes" to listOf(
        LinkSpec("a", 25, kbps = { if (it % 2.3 < 0.12) 900 else 9_000 }),
        LinkSpec("b", 45, kbps = { if (it % 3.1 < 0.12) 900 else 9_000 }),
    ),
    // прогулка 19.12.2026: сотовая одна, ничего не теряет, но копит очередь без дна. 600 — меньше прежнего минимума
    "street" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it in 12.0..24.0) 600 else 6_000 })),
    // одна заминка на секунду: на той же прогулке она уронила битрейт с 4056 до 800
    "hiccup" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it in 14.0..15.0) 0 else 9_000 })),
    // сотовая замирает, ничего не теряя: поток и битрейт обязаны вернуться, а картинка — остаться целой
    "hiccup08" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it in 10.0..10.8 || it in 20.0..20.8) 0 else 8_000 })),
    "hiccup14" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it in 10.0..11.4 || it in 22.0..23.4) 0 else 8_000 })),
    "hiccup2" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it in 12.0..14.0) 0 else 8_000 })),
    "freezes" to listOf(LinkSpec("cell", 30, jitterMs = 20, queueMs = 60_000, kbps = { if (it % 7.0 in 3.0..4.4) 0 else 8_000 })),
    // далёкий сервер: очереди нет, просто отвечает долго. Битрейт обязан дорасти до максимума
    "far600" to listOf(LinkSpec("cell", 300, jitterMs = 20, queueMs = 60_000, kbps = { 8_000 })),
    "far1400" to listOf(LinkSpec("cell", 685, jitterMs = 20, queueMs = 60_000, kbps = { 8_000 })),
    // сеть сузилась и такой осталась: сколько раз автобитрейт упрётся в потолок снова
    "step" to listOf(LinkSpec("a", 25, kbps = { if (it > 12.0) 1_200 else 3_500 }), LinkSpec("b", 40, kbps = { if (it > 12.0) 1_200 else 3_500 })),
    "squeeze" to listOf(
        LinkSpec("a", 25, kbps = { if (it in 12.0..24.0) 750 else 3_500 }),
        LinkSpec("b", 40, kbps = { if (it in 12.0..24.0) 750 else 3_500 }),
    ),
)

private class Sent(val frame: Int, val voice: Boolean, val bytes: Int)

/** Темп сокету задаём как приложение: плюс звук и 15 % на повторы, ещё четверть добавит сама libsrt. */
private const val AUDIO_KBPS = 128

fun main(args: Array<String>) {
    val opt = args.associate { it.substringBefore('=') to it.substringAfter('=') }
    val scenario = opt.getValue("scenario")
    if (scenario in goLiveScenarios) return goLive(opt, scenario)
    val specs = if (scenario == "walk25") listOf(walk25(opt["from"]?.toInt() ?: 0, opt["good"]?.toDouble() ?: 10.0)) else requireNotNull(scenarios[scenario]) { "нет сценария $scenario: ${scenarios.keys}" }
    val seconds = opt["sec"]?.toInt() ?: 32
    val latency = opt["latency"]?.toInt() ?: 1_000
    val kbps = opt["kbps"]?.toInt() ?: 4_000
    val bwScale = opt["bw"] ?: "8"
    val abrOn = opt["abr"] == "1"
    val trace = opt["trace"] == "1"
    // голос отдельно от картинки, как в приложении
    val voice = opt["voice"] == "1"

    val over = opt["over"]?.toDouble() ?: 1.0
    val floor = opt["floor"]?.toInt() ?: 150

    val params = if (opt["reserve"] == "0") WindowParams(reserve = null) else WindowParams.DEFAULT
    val bond = Bond(specs, InetSocketAddress("127.0.0.1", 5_000), params).also { it.start() }
    repeat(50) { if (!bond.established) Thread.sleep(100) }
    if (!bond.established) fail("бондинг не зарегистрировался")

    val received = File("/tmp/received.txt")
    val sender = ProcessBuilder(
        "standsrt", "send", "127.0.0.1", "${bond.localPort}", opt.getValue("pub"), "$latency", opt["start"] ?: "$kbps", "$seconds", bwScale,
        opt["oh"] ?: "25",
    ).apply { if (voice) environment()["VOICE"] = "1" }.redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val receiver = ProcessBuilder(
        "standsrt", "recv", "127.0.0.1", opt.getValue("playPort"), opt.getValue("play"), "120", received.path,
    ).redirectErrorStream(true).redirectOutput(File("/tmp/recv.log")).start()

    val abrConfig = AbrConfig(minKbps = 800, maxKbps = kbps, latencyMs = latency, floorKbps = floor).let {
        if (voice) it.copy(extraKbps = 200, thinExtraKbps = 80) else it
    }
    // с какого битрейта начать: в приложении после обрыва на слабой сети — с 800, см. WeakStart
    val start = opt["start"]?.toInt() ?: abrConfig.startKbps
    val abr = if (abrOn) abrController(abrConfig, voiceFirst = voice).apply { reset(start) } else null
    val links = LinksSignal()
    val pace = SendPace().apply { onBitrate(start, System.nanoTime()) }
    val input = InputRate()
    // least — ниже этого кодер не сжимает, как ни проси; measured=0 — темп верит заданному битрейту, как до 20.12.2026
    val least = opt["least"]?.toInt() ?: 0
    val measured = opt["measured"] != "0"
    val sent = ArrayList<Sent>()
    var sentBytes = 0L
    var sparing = Sparing.None
    val rates = ArrayList<Double>()
    val rtts = ArrayList<Double>()
    val commands = sender.outputStream.bufferedWriter()
    sender.inputStream.bufferedReader().forEachLine { line ->
        val f = line.split(' ')
        if (f[0] == "P") {
            sent.add(Sent(f[2].toInt(), f[3] == "1", f[4].toInt()))
            sentBytes += f[4].toLong()
        } else {
            rtts.add(f[1].toDouble())
            rates.add(f[8].toDouble())
            if (trace) println("T|$scenario|${sent.lastOrNull()?.frame?.div(FPS.toDouble()) ?: 0.0}|" + f.drop(1).joinToString("|") + "|${links.queueMs}")
            if (abr != null) {
                links.update(bond.loads)
                val decision = abr.onSample(
                    AbrSample(
                        nowNanos = System.nanoTime(),
                        rttMs = f[1].toDouble().toInt(),
                        sndBufferMs = f[5].toInt(),
                        deliveredBytesTotal = f[10].toLong().coerceAtLeast(0L),
                        pktLossTotal = f[2].toInt(),
                        pktDropTotal = f[4].toInt(),
                        linkQueueMs = links.queueMs,
                        lostShare = links.lostShare,
                        freeLink = links.freeLink,
                        thinAudio = sparing.thinAudio,
                    ),
                )
                if (trace && decision.changed) println("A|$scenario|${decision.targetKbps}|${decision.reason}")
                val now = System.nanoTime()
                input.onTotal(sentBytes, now)
                val paceChanged = pace.onStats(f[5].toInt(), f[1].toDouble().toInt(), now, if (measured) input.kbps else 0) or
                    (decision.changed && pace.onBitrate(decision.targetKbps, now))
                runCatching {
                    if (decision.changed) commands.write("b${maxOf(least, (decision.targetKbps * over).toInt())}\n")
                    if (voice && decision.sparing != sparing) {
                        sparing = decision.sparing
                        commands.write("s${if (sparing.stillPicture) 1 else 0}\na${if (sparing.thinAudio) 1 else 0}\n")
                    }
                    if (paceChanged) commands.write("p${(pace.kbps + AUDIO_KBPS) * 115 / 100}\n")
                    commands.flush()
                }
            }
        }
    }
    val code = sender.waitFor()
    if (!receiver.waitFor(3, TimeUnit.SECONDS)) receiver.destroy()
    bond.stop()
    if (scenario == "walk25" && received.exists()) return reportWalk(opt, bond, sent, received, seconds, code != 0)
    if (code != 0 || !received.exists()) {
        println(File("/tmp/recv.log").readText())
        fail("отправитель завершился с кодом $code")
    }
    report(opt, scenario, specs, bond, sent, received, rates, rtts, seconds)
}

/** Сколько кадров дошло до зрителя за весь отрезок. Обрыв прогон заканчивает: дальше приложение переподключалось бы. */
private fun reportWalk(opt: Map<String, String>, bond: Bond, sent: List<Sent>, received: File, seconds: Int, broken: Boolean) {
    val delays = HashMap<Int, Double>()
    received.forEachLine { line -> line.split(' ').takeIf { it.size == 2 }?.let { (seq, ns) -> delays.putIfAbsent(seq.toInt(), ns.toLong() / 1e6) } }
    val frames = sent.indices.filter { !sent[it].voice }.groupBy { sent[it].frame }.toSortedMap()
    val seen = frames.filterValues { all -> all.all { (delays[it] ?: 1e9) <= LATE_MS } }.keys.toIntArray()
    val voices = sent.indices.filter { sent[it].voice }
    if (voices.isNotEmpty()) {
        val inTime = voices.filter { (delays[it] ?: 1e9) <= LATE_MS }
        // без кадров видео OBS молчит, даже если голос дошёл
        val heard = inTime.map { sent[it].frame }.filter { frame -> seen.any { it in frame - 2 * FPS..frame } }
        val silence = (listOf(0) + heard + (seconds * FPS)).zipWithNext { a, b -> b - a }.max().toDouble() / FPS
        println("A|voice|${opt["start"]}|с ${opt["from"] ?: 0}|голос ${inTime.size * 100 / voices.size}|слышно ${heard.size * 100 / voices.size}|тишина ${"%.1f".format(Locale.ROOT, silence)}")
    }
    val whole = frames.values.filter { all -> all.all { it in delays } }
    val total = seconds * FPS
    val inTime = whole.count { all -> all.all { delays.getValue(it) <= LATE_MS } }
    println(
        "A|walk25|с ${opt["from"] ?: 0}|вовремя ${inTime * 100 / total} %|поздно ${(whole.size - inTime) * 100 / total} %|" +
            if (broken) "обрыв на ${(sent.lastOrNull()?.frame ?: 0) / FPS} с" else "без обрыва",
    )
    val bySecond = sent.indices.groupBy { sent[it].frame / FPS }
    println("T|walk25|задержка по секундам|" + (0 until seconds).joinToString(" ") { second ->
        val all = bySecond[second].orEmpty()
        val came = all.mapNotNull(delays::get)
        if (came.isEmpty()) "-" else "%.1f/%d".format(Locale.ROOT, came.average() / 1_000, came.size * 100 / all.size)
    })
    println("RESULT|walk25")
}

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
            "RESULT|%s|%s|%s|%s|%s|%.1f|%.1f|%.2f|%.1f|%.1f|%.0f|%.0f|%.0f|%.0f|%s",
            opt["server"],
            scenario,
            opt["latency"] ?: "1000",
            if (opt["abr"] == "1") "abr" else "-",
            (opt["bw"] ?: "8") + (opt["oh"]?.let { "/oh$it" } ?: ""),
            100.0 * bond.retransmitted / bond.originals.coerceAtLeast(1),
            100.0 * wasted / bond.originals.coerceAtLeast(1),
            100.0 * missing.size / inWindow.size,
            100.0 * sorted.count { it > LATE_MS } / inWindow.size,
            damaged.toDouble() / FPS,
            rates.drop(WARMUP_SEC * STATS_PER_SECOND).average(),
            rtts.drop(WARMUP_SEC * STATS_PER_SECOND).average(),
            sorted[sorted.size / 2],
            sorted[sorted.size * 99 / 100],
            if (specs.size > 1) "${bond.shares()} запас ${if (opt["reserve"] == "0") "выкл" else bond.spares()}" else "100%",
        ),
    )
}

private const val STATS_PER_SECOND = 5

/** Обычная задержка стенда — 1650 мс. Пакет на секунду позже SRT ещё отдаст, но эфир на нём уже стоял. */
private const val LATE_MS = 2_650.0

private fun fail(message: String): Nothing {
    println("FAIL $message")
    exitProcess(1)
}
