package n7.srtla.stand

import java.io.File
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

private const val PRESS_TO_OUTAGE_SEC = 12.0

/** Эфир короче этого — не эфир: сервер ответил «занято» уже после рукопожатия. */
private const val REAL_LIVE_SEC = 2.0

private class GoLive(val backSec: Double = 0.0, vararg val links: LinkSpec)

private fun slow(rttMs: Int) = LinkSpec("cell", rttMs / 2, jitterMs = 20)
private val wifi = LinkSpec("wifi", 3)
private val cell = LinkSpec("cell", 30, jitterMs = 10)
private val always = { _: Double -> true }

/** Сотовой [sec] секунд нет, потом она отдаёт всё, что накопил модем. */
private fun outage(sec: Int, keepsQueue: Boolean) = GoLive(
    PRESS_TO_OUTAGE_SEC + sec,
    LinkSpec("cell", 30, jitterMs = 10, dead = { it in PRESS_TO_OUTAGE_SEC..PRESS_TO_OUTAGE_SEC + sec }, keepsQueue = keepsQueue),
)

/** Сотовая первая: в таком порядке их отдаёт Android. */
internal val goLiveScenarios: Map<String, Any> = mapOf(
    "go-good" to GoLive(0.0, cell, wifi),
    "go-single" to GoLive(0.0, cell),
    "go-dead" to GoLive(0.0, LinkSpec("cell", 30, dead = always), wifi),
    "go-deadwifi" to GoLive(0.0, cell, LinkSpec("wifi", 3, dead = always)),
    "go-slow3" to GoLive(0.0, slow(3_000), wifi),
    "go-only1" to GoLive(0.0, slow(1_000)),
    "go-only2" to GoLive(0.0, slow(2_000)),
    "go-only3" to GoLive(0.0, slow(3_000)),
    "go-both2" to GoLive(0.0, slow(2_000), slow(1_500)),
    "go-loss" to GoLive(0.0, LinkSpec("cell", 60, loss = 0.15)),
    "go-back20" to outage(20, keepsQueue = true),
    "go-back80" to outage(80, keepsQueue = true),
    "go-lost20" to outage(20, keepsQueue = false),
    "go-lost80" to outage(80, keepsQueue = false),
    // дома: Wi-Fi пропал, сотовая мертва ещё 56 с — как в 18:48:49
    "go-leave" to GoLive(
        PRESS_TO_OUTAGE_SEC + 56,
        LinkSpec("cell", 30, jitterMs = 10, dead = { it in PRESS_TO_OUTAGE_SEC..PRESS_TO_OUTAGE_SEC + 56 }, keepsQueue = true),
        LinkSpec("wifi", 3, broken = { it >= PRESS_TO_OUTAGE_SEC }),
    ),
)

/** Паузы между попытками. "old" — до 19.12.2026; "new" повторяет ReconnectPause и awaitRetry из приложения. */
private class Pauses(private val old: Boolean) {
    private var attempt = 0
    private var lostAt = 0.0

    fun onRealLiveEnded(sec: Double) {
        attempt = 0
        lostAt = sec
    }

    fun next(sec: Double): Double {
        attempt++
        if (old) return minOf(30, 1 shl minOf(attempt, 5)).toDouble()
        if (lostAt > 0 && sec - lostAt < 8) return 1.0
        return listOf(2.0, 4.0, 5.0)[minOf(attempt, 3) - 1]
    }
}

/**
 * Сколько проходит от кнопки «В эфир» (или от возвращения сети) до эфира: настоящие libsrt, приёмник и SRS,
 * поддельная только сеть.
 */
internal fun goLive(opt: Map<String, String>, scenario: String) {
    val plan = goLiveScenarios.getValue(scenario) as GoLive
    val old = opt["pause"] == "old"
    val handshakeMs = opt["hs"] ?: "12000"
    val pressed = System.nanoTime()
    fun sec() = (System.nanoTime() - pressed) / 1e9
    val bond = Bond(plan.links.toList(), InetSocketAddress("127.0.0.1", 5_000), trace = opt["trace"] == "1").also { it.start() }

    var arrivals = 0
    var working = emptySet<Int>()
    // снимок линков в приложении публикуется на каждом тике
    fun look() {
        val now = bond.loads.filter { it.alive }.mapTo(HashSet()) { it.id }
        if (!working.containsAll(now)) arrivals++
        working = now
    }

    val pauses = Pauses(old)
    var firstLive = -1.0
    var liveAfterBack = -1.0
    var attempts = 0
    var sender: Process? = null
    val limit = plan.backSec + 70
    while (sec() < limit && liveAfterBack < 0) {
        attempts++
        val seen = arrivals
        val log = File("/tmp/live$attempts.txt")
        val process = ProcessBuilder("standsrt", "live", "127.0.0.1", "${bond.localPort}", opt.getValue("pub"), "1000", handshakeMs, "400")
            .redirectErrorStream(true).redirectOutput(log).start()
        sender = process
        var up = -1.0
        while (process.isAlive && sec() < limit) {
            Thread.sleep(5)
            look()
            if (up < 0 && log.length() > 0 && log.readText().lineSequence().any { it == "U" }) up = sec()
            if (up < 0 || sec() - up < REAL_LIVE_SEC) continue
            if (firstLive < 0) firstLive = up
            if (up >= plan.backSec) liveAfterBack = up
            if (liveAfterBack >= 0) break
        }
        if (opt["trace"] == "1") println("T|попытка $attempts кончилась на ${"%.1f".format(sec())} с, эфир с ${"%.1f".format(up)}")
        if (liveAfterBack >= 0) break
        if (up >= 0 && sec() - up >= REAL_LIVE_SEC) pauses.onRealLiveEnded(sec())
        val pause = pauses.next(sec())
        val from = sec()
        while (sec() - from < pause) {
            Thread.sleep(5)
            look()
            if (!old && sec() - from >= minOf(pause, 0.5) && arrivals != seen) break
        }
    }
    // дать медленным линкам договорить: лишнее видно и после выхода в эфир
    Thread.sleep(if (plan.backSec > 0) 5_000 else 10_000)
    // поздние ответы по медленному линку могут и оборвать уже начатый эфир
    val held = sender?.isAlive == true
    sender?.destroyForcibly()?.waitFor(1, TimeUnit.SECONDS)
    bond.stop()

    val rec = File("/tmp/rec.log").readLines()
    fun count(text: String) = rec.count { text in it }
    val waited = if (liveAfterBack < 0) Double.NaN else liveAfterBack - plan.backSec
    println(
        String.format(
            Locale.ROOT, "RESULT|%s|до эфира %.2f с|попыток %d|групп %d|вступлений %d|нет группы %d|чужая группа %d|адрес занят %d|%s",
            scenario, waited, attempts, count("Group registered"), count("] Connection registration") - count("Connection registration failed"),
            count("No group found"), count("group ID mismatch"), count("already registered"),
            if (held) "эфир держится" else "ЭФИР ОБОРВАЛСЯ",
        ),
    )
    exitProcess(0)
}
