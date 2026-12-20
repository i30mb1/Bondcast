package n7.srtla.model

import n7.srtla.abr.AbrConfig
import n7.srtla.scheduler.WindowParams
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random

/** Опыт: что делать на очень слабой сети, чтобы дошёл звук. Не тест: запускать main. */
internal object VoiceStudy {
    class Net(val seconds: Int, val links: (Int) -> List<LinkSpec>, val dark: (Double) -> Boolean = { false })

    private fun slow(kbps: (Double) -> Double, loss: Double = 0.0) = LinkSpec("cell", 30, 20, loss, queueMs = 60_000, kbps = kbps)
    private fun fell(k: Int) = Net(90, { listOf(slow({ if (it < 20 || it > 70) 6_000.0 else k.toDouble() })) })
    fun flat(k: Int) = Net(90, { listOf(slow({ k.toDouble() })) })

    /** Сеть у окна: 120–480 кбит/с, меняется каждые 1–4 с. */
    fun jumpy(seed: Int, seconds: Int, from: Double = 120.0, to: Double = 480.0): DoubleArray {
        val r = Random(seed * 7_001)
        val out = DoubleArray(seconds + 1)
        var i = 0
        while (i <= seconds) {
            val v = from + r.nextDouble() * (to - from)
            repeat(1 + r.nextInt(4)) { if (i <= seconds) out[i++] = v }
        }
        return out
    }

    private fun hiccup(seed: Int): (Double) -> Double {
        val r = Random(seed * 53)
        val spans = ArrayList<ClosedFloatingPointRange<Double>>()
        var at = 10.0
        while (at < 120) {
            val len = 0.3 + r.nextDouble() * 1.2
            spans.add(at..at + len)
            at += len + 6 + r.nextDouble() * 14
        }
        return { t -> if (spans.any { t in it }) 0.0 else 8_000.0 }
    }

    val nets: Map<String, Net> = linkedMapOf(
        "была хорошая, стала 120" to fell(120), "была хорошая, стала 200" to fell(200), "была хорошая, стала 300" to fell(300),
        "была хорошая, стала 400" to fell(400), "была хорошая, стала 600" to fell(600),
        "ровная 120" to flat(120), "ровная 150" to flat(150), "ровная 200" to flat(200), "ровная 250" to flat(250), "ровная 300" to flat(300),
        "ровная 400" to flat(400), "ровная 600" to flat(600), "ровная 800" to flat(800), "ровная 1000" to flat(1_000), "ровная 1500" to flat(1_500),
        "скачет 120-480" to Net(120, { s -> jumpy(s, 120).let { a -> listOf(slow({ t -> a[t.toInt().coerceAtMost(120)] }, 0.003)) } }),
        "окно WiFi умер" to Net(100, { s ->
            val a = jumpy(s, 100)
            listOf(wifi({ if (it > 33.5) 800.0 else 20_000.0 }, dead = { it > 34.5 }), slow({ t -> a[t.toInt().coerceAtMost(100)] }, 0.003))
        }),
        "WiFi умер, 300" to Net(90, { listOf(wifi(dead = { it in 30.0..65.0 }), slow({ 300.0 }, 0.001)) }),
        "WiFi умер, 2000" to Net(90, { listOf(wifi(dead = { it in 30.0..65.0 }), slow({ 2_000.0 }, 0.001)) }),
        "WiFi умер, 8000" to Net(90, { listOf(wifi(dead = { it in 30.0..65.0 }), slow({ 8_000.0 }, 0.001)) }),
        "WiFi умер, 1000" to Net(90, { listOf(wifi(dead = { it in 30.0..65.0 }), slow({ 1_000.0 }, 0.001)) }),
        "WiFi ушёл плавно, 300" to Net(90, { listOf(wifi({ if (it < 26 || it > 60) 20_000.0 else maxOf(50.0, 20_000 * Math.pow(0.4, it - 26)) }), slow({ 300.0 }, 0.001)) }),
        "прогулка слабая" to Net(WalkTrace.deep.size, { listOf(StreetNet.cell(WalkTrace.deep)) }, { it in 50.0..219.0 }),
        "прогулка быстрая" to Net(WalkTrace.busy.size, { listOf(StreetNet.cell(WalkTrace.busy)) }),
        "прогулка камера" to Net(WalkTrace.edge.size, { listOf(StreetNet.cell(WalkTrace.edge)) }, { it < 32 || it > 58 }),
        "улица 800" to Net(120, { s -> listOf(StreetNet.cell(s, 120, 800.0)) }),
        "улица 1500" to Net(120, { s -> listOf(StreetNet.cell(s, 120, 1_500.0)) }),
        "улица 3000" to Net(120, { s -> listOf(StreetNet.cell(s, 120, 3_000.0)) }),
        "улица 6000" to Net(120, { s -> listOf(StreetNet.cell(s, 120, 6_000.0)) }),
        "две 2000 и 2000" to Net(120, { s -> listOf(StreetNet.cell(s + 100, 120, 2_000.0), StreetNet.cell(s + 200, 120, 2_000.0)) }),
        "сотовая с заминками" to Net(120, { s -> listOf(LinkSpec("cell", 25, 15, 0.001, 60_000, hiccup(s))) }),
        "далёкий 600, потери 2%" to Net(90, { listOf(LinkSpec("cell", 300, 20, 0.02, 60_000, { 8_000.0 })) }),
        "далёкий 600, слабый 1200, 2%" to Net(90, { listOf(LinkSpec("cell", 300, 20, 0.02, 60_000, { 1_200.0 })) }),
        "потери 10%" to Net(90, { listOf(LinkSpec("cell", 40, 20, 0.1, 60_000, { 8_000.0 })) }),
        "потери 10%, 1200" to Net(90, { listOf(LinkSpec("cell", 40, 20, 0.1, 60_000, { 1_200.0 })) }),
        "темнота" to Net(90, { listOf(LinkSpec("cell", 40, 20, 0.003, 60_000, { 8_000.0 })) }, { true }),
        "темнота с заминками" to Net(120, { s -> listOf(LinkSpec("cell", 25, 15, 0.001, 60_000, hiccup(s))) }, { true }),
        "WiFi хороший" to Net(90, { listOf(wifi()) }),
        "WiFi и сотовая 50" to Net(90, { listOf(wifi(), cell { 50.0 }) }),
    )

    class Variant(val voiceFirst: Boolean, val rig: VoiceRig = VoiceRig())

    val variants: Map<String, Variant> = linkedMapOf(
        "без правила" to Variant(false),
        "голос вперёд" to Variant(true),
        "прежняя камера" to Variant(true, VoiceRig(encoder = null)),
        "кадры 600 байт" to Variant(true, VoiceRig(stillBytes = 600.0)),
        // кодер с постоянным битрейтом добивает поток до 150 кбит/с и на замершей картинке
        "кадры 2300 байт" to Variant(true, VoiceRig(stillBytes = 2_300.0)),
        "звук не тоньше" to Variant(true, VoiceRig(thin = Sound("128", 564, 1.0))),
    )

    fun run(net: Net, variant: Variant, seed: Int, trace: ((String) -> Unit)? = null): VoiceResult {
        val config = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000, floorKbps = 150, extraKbps = 200, thinExtraKbps = 80)
        return VoiceModel(net.links(seed), WindowParams(), seed, net.seconds, Camera(seed, net.seconds, variant.rig.encoder, net.dark), config, variant.voiceFirst, variant.rig, trace).run()
    }

    fun table(nets: Map<String, Net>, variants: Map<String, Variant>, seeds: Int, threads: Int) {
        val pool = Executors.newFixedThreadPool(threads)
        for ((name, net) in nets) {
            println("\n== $name")
            println("%-20s %6s %7s %7s %7s %7s | %7s %6s %7s %7s %7s | %6s %5s %5s %7s %5s".format("", "звук%", "дыр/мин", ">0.2с/м", "ср,мс", "макс,с", "битых%", "к/с", "стоит%", "стоп,с", "видео", "задано", "тонк%", "перех", "очер,с", "конец%"))
            for ((v, p) in variants) {
                val all = (1..seeds).map { seed -> pool.submit(Callable { run(net, p, seed) }) }.map { it.get() }
                fun m(of: (VoiceResult) -> Double) = all.map(of).average()
                println("%-20s %6.1f %7.1f %7.1f %7.0f %7.1f | %7.1f %6.1f %7.1f %7.1f %7.0f | %6.0f %5.0f %5.1f %7.1f %5.1f".format(
                    v, m { it.audio }, m { it.gaps }, m { it.longGaps }, m { it.gapMean }, m { it.gapMax } / 1000,
                    m { it.broken }, m { it.cleanFps }, m { it.frozen }, m { it.freezeMax }, m { it.video }, m { it.target }, m { it.thin }, m { it.switches }, m { it.queue }, m { it.late }))
            }
        }
        pool.shutdown()
    }

    @JvmStatic
    fun main(args: Array<String>) {
        System.setOut(java.io.PrintStream(System.out, true, "UTF-8"))
        val net = args.getOrElse(0) { "" }
        val variant = args.getOrElse(1) { "" }
        val seeds = args.getOrElse(2) { "24" }.toInt()
        val threads = args.getOrElse(3) { "8" }.toInt()
        val chosenNets = nets.filterKeys { net.isEmpty() || net.split(";").any { n -> it.startsWith(n) } }
        val chosen = variants.filterKeys { variant.isEmpty() || it in variant.split(";") }
        if (seeds < 0) run(chosenNets.values.first(), chosen.values.first(), -seeds, ::println) else table(chosenNets, chosen, seeds, threads)
    }
}
