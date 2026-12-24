package n7.srtla.model

import n7.srtla.abr.AbrConfig
import n7.srtla.scheduler.WindowParams
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Опыт: что даёт и чего стоит правка автобитрейта на одних и тех же сетях. Не тест: запускать main. */
internal object CeilingStudy {
    private fun flat(kbps: Int, seconds: Int = 90, queueMs: Int = 60_000) =
        VoiceStudy.Net(seconds, { listOf(LinkSpec("cell", 30, 20, 0.0005, queueMs, kbps = { kbps.toDouble() })) })

    private fun walk(trace: IntArray) = VoiceStudy.Net(trace.size, { listOf(StreetNet.cell(trace)) })

    private fun street(kbps: Int) = VoiceStudy.Net(120, { s -> listOf(StreetNet.cell(s, 120, kbps.toDouble())) })

    /** Момент аварии гуляет относительно ключевого кадра: от этого зависит, сколько лишнего успело уйти. */
    private fun moment(seed: Int) = 70 + kotlin.random.Random(seed * 101 + 5).nextDouble() * 2

    /** Сотовая одна: 10 Мбит/с, на двадцать секунд [kbps], потом снова 10. */
    private fun crash(kbps: Int) = VoiceStudy.Net(120, { s ->
        val at = moment(s)
        listOf(LinkSpec("cell", 30, 20, 0.0005, 60_000, { if (it in at..at + 20) kbps.toDouble() else 10_000.0 }))
    })

    /** Простая сцена посреди сложной, и пока она шла, сеть просела с 15 Мбит/с до [kbps]. Кодер — «простая середина». */
    private fun easyCrash(kbps: Int) = VoiceStudy.Net(120, { listOf(LinkSpec("cell", 30, 20, 0.0005, 60_000, { if (it > 62) kbps.toDouble() else 15_000.0 })) })

    private fun wifiDied(cellKbps: Int) =
        VoiceStudy.Net(120, { s -> moment(s).let { at -> listOf(wifi(dead = { it > at }), LinkSpec("cell", 30, 20, 0.001, 60_000, { cellKbps.toDouble() })) } })

    private fun wifiLeft(cellKbps: Int) = VoiceStudy.Net(120, {
        listOf(wifi({ if (it < 70) 20_000.0 else maxOf(50.0, 20_000 * Math.pow(0.4, it - 70)) }), LinkSpec("cell", 30, 20, 0.001, 60_000, { cellKbps.toDouble() }))
    })

    /** У сотовой честный долгий ответ, [oneWayMs] в одну сторону, а скорость хорошая. Wi-Fi рядом и пропал на [seconds] секунд. */
    private fun farCell(oneWayMs: Int, seconds: Int) = VoiceStudy.Net(75, { s ->
        val at = moment(s) - 30
        listOf(wifi(dead = { it in at..at + seconds }), LinkSpec("cell", oneWayMs, 15 + oneWayMs / 5, 0.002, 60_000, { 10_000.0 }))
    })

    /** Старт через обе сети, сервер далеко. */
    private fun farStart(oneWayMs: Int, kbps: Int) = VoiceStudy.Net(20, {
        listOf(LinkSpec("wifi", oneWayMs, 5, 0.0, 60_000, { 20_000.0 }), LinkSpec("cell", oneWayMs + 30, 21 + oneWayMs / 5, 0.001, 60_000, { kbps.toDouble() }))
    })

    /** Раз в 6–20 секунд сеть замирает на 0,3–1,5 с. */
    private fun hiccups(seed: Int, seconds: Int, kbps: Double): LinkSpec {
        val random = kotlin.random.Random(seed * 53 + 1)
        val open = BooleanArray(seconds * 10 + 1) { true }
        var i = 100
        while (i < open.size) {
            repeat(3 + random.nextInt(13)) { if (i < open.size) open[i++] = false }
            i += 60 + random.nextInt(140)
        }
        return LinkSpec("cell", 25, 15, 0.001, 60_000, { if (open[(it * 10).toInt()]) kbps else 0.0 })
    }

    /** Домашний Wi-Fi не ровный: скорость гуляет, раз в 10–20 секунд короткий провал. */
    private fun home(seed: Int, kbps: Int): LinkSpec {
        val random = kotlin.random.Random(seed * 211)
        val at = DoubleArray(901) { kbps * (0.7 + random.nextDouble() * 0.6) }
        var i = 100
        while (i < at.size) {
            repeat(1 + random.nextInt(4)) { if (i < at.size) at[i++] = kbps * 0.1 }
            i += 100 + random.nextInt(100)
        }
        return LinkSpec("wifi", 4, 8, 0.0005, 3_000, { at[(it * 10).toInt().coerceAtMost(900)] })
    }

    /** Сеть 20 Мбит/с, раз в [every] секунд замирает на 0,8 с. */
    private fun stalls(every: Int) =
        VoiceStudy.Net(600, { listOf(LinkSpec("cell", 30, 20, 0.0005, 60_000, { if (it > 10 && it % every < 0.8) 0.0 else 20_000.0 })) })

    /** Две скорости по очереди: секунд и кбит/с. */
    private fun swing(seconds: Int, first: Pair<Int, Int>, second: Pair<Int, Int>) = VoiceStudy.Net(seconds, {
        listOf(LinkSpec("cell", 30, 20, 0.0005, 60_000, { (if (it % (first.first + second.first) < first.first) first else second).second.toDouble() }))
    })

    /** Каждые 3–10 с новая скорость между [from] и [to]. */
    private fun steps(from: Int, to: Int) = VoiceStudy.Net(300, { seed ->
        val random = kotlin.random.Random(seed * 911)
        val at = ArrayList<Double>()
        while (at.size <= 300) (from + random.nextDouble() * (to - from)).let { kbps -> repeat(3 + random.nextInt(8)) { at += kbps } }
        listOf(LinkSpec("cell", 30, 20, 0.0005, 60_000, { at[it.toInt()] }))
    })

    val nets: Map<String, VoiceStudy.Net> = linkedMapOf(
        "прогулка слабая" to VoiceStudy.nets.getValue("прогулка слабая"),
        "прогулка быстрая" to VoiceStudy.nets.getValue("прогулка быстрая"),
        "прогулка камера" to VoiceStudy.nets.getValue("прогулка камера"),
        "прогулка с пилой" to walk(WalkTrace.saw), "прогулка застрявшая" to walk(WalkTrace.stuck), "прогулка 3G" to walk(WalkTrace.threeG), "прогулка вечером" to walk(WalkTrace.evening),
        "сотовая 300" to flat(300), "сотовая 400" to flat(400), "сотовая 800" to flat(800), "скачет 120-480" to VoiceStudy.nets.getValue("скачет 120-480"),
        "окно WiFi умер" to VoiceStudy.nets.getValue("окно WiFi умер"), "улица 800" to street(800), "сотовая 1000" to flat(1_000), "сотовая 2500" to flat(2_500),
        "сотовая 600" to flat(600), "сотовая 1500" to flat(1_500),
        "сотовая 3000" to flat(3_000), "сотовая 5000" to flat(5_000), "сотовая 7000" to flat(7_000),
        "сотовая 10000" to flat(10_000), "сотовая 15000" to flat(15_000),
        "мелкая очередь 3000" to flat(3_000, queueMs = 120), "мелкая очередь 7000" to flat(7_000, queueMs = 120),
        "улица 1500" to street(1_500), "улица 3000" to street(3_000), "улица 6000" to street(6_000), "улица 10000" to street(10_000), "улица 20000" to street(20_000),
        "провал 600" to crash(600), "провал 1000" to crash(1_000), "провал 1500" to crash(1_500), "провал 2000" to crash(2_000),
        "провал 3000" to crash(3_000), "провал 5000" to crash(5_000),
        "сцена 1500" to easyCrash(1_500), "сцена 2500" to easyCrash(2_500), "сцена 3000" to easyCrash(3_000), "сцена 4000" to easyCrash(4_000),
        "WiFi умер, 600" to wifiDied(600), "WiFi умер, 1000" to wifiDied(1_000), "WiFi умер, 1500" to wifiDied(1_500), "WiFi умер, 2000" to wifiDied(2_000), "WiFi умер, 3000" to wifiDied(3_000), "WiFi умер, 5000" to wifiDied(5_000), "WiFi умер, 7000" to wifiDied(7_000),
        "WiFi ушёл плавно, 1000" to wifiLeft(1_000), "WiFi ушёл плавно, 3000" to wifiLeft(3_000),
        "WiFi дома 50000" to VoiceStudy.Net(90, { s -> listOf(home(s, 50_000)) }),
        "WiFi дома 12000" to VoiceStudy.Net(90, { s -> listOf(home(s, 12_000)) }),
        "WiFi и сотовая 50" to VoiceStudy.nets.getValue("WiFi и сотовая 50"),
        "две по 5000" to VoiceStudy.Net(90, { listOf(LinkSpec("a", 30, 20, 0.0005, 60_000, { 5_000.0 }), LinkSpec("b", 45, 20, 0.0005, 60_000, { 5_000.0 })) }),
        "сотовая с заминками" to VoiceStudy.nets.getValue("сотовая с заминками"),
        "потери 7%" to VoiceStudy.Net(90, { listOf(LinkSpec("cell", 40, 20, 0.07, 30_000, { 12_000.0 })) }),
        "далёкий 600, потери 2%" to VoiceStudy.nets.getValue("далёкий 600, потери 2%"),
        "заминки 20000" to VoiceStudy.Net(120, { s -> listOf(hiccups(s, 120, 20_000.0)) }),
        "долго 7000" to flat(7_000, 600), "долго мелкая 7000" to flat(7_000, 600, 120),
        "долго заминки 8000" to VoiceStudy.Net(600, { s -> listOf(hiccups(s, 600, 8_000.0)) }),
        "долго улица 10000" to VoiceStudy.Net(600, { s -> listOf(StreetNet.cell(s, 600, 10_000.0)) }),
        "долго улица 20000" to VoiceStudy.Net(600, { s -> listOf(StreetNet.cell(s, 600, 20_000.0)) }),
        "6000 потери 3%" to VoiceStudy.Net(90, { listOf(LinkSpec("cell", 40, 20, 0.03, 60_000, { 6_000.0 })) }),
        "6000 далёкий 250" to VoiceStudy.Net(90, { listOf(LinkSpec("cell", 125, 20, 0.0005, 60_000, { 6_000.0 })) }),
        "сотовая 6000" to flat(6_000),
        "замирает раз в 12 с" to stalls(12), "замирает раз в 18 с" to stalls(18), "замирает раз в 45 с" to stalls(45),
        "2500 и 200" to swing(330, 45 to 2_500, 10 to 200), "600 и 4000" to swing(300, 10 to 600, 10 to 4_000),
        "ступени 200-2000" to steps(200, 2_000), "ступени 800-5000" to steps(800, 5_000),
        "далёкая 150 пропал 4" to farCell(150, 4), "далёкая 300 пропал 4" to farCell(300, 4), "далёкая 300 пропал 20" to farCell(300, 20),
        "далёкий старт 150, 5000" to farStart(150, 5_000), "далёкий старт 300, 5000" to farStart(300, 5_000), "далёкий старт 300, 170" to farStart(300, 170),
        "старт 1000" to flat(1_000, 12), "старт 2000" to flat(2_000, 12), "старт 3000" to flat(3_000, 12),
        "старт 5000" to flat(5_000, 12), "старт 10000" to flat(10_000, 12), "старт WiFi" to VoiceStudy.Net(12, { listOf(wifi()) }),
    ) + BalconyNet.nets

    val encoders: Map<String, (Int, Int) -> PhoneEncoder> = linkedMapOf(
        "сложная" to { _, _ -> PhoneEncoder.complex },
        "смена сцен" to { s, t -> PhoneEncoder.mixed(s, t) },
        "послушный" to { _, _ -> PhoneEncoder.obedient },
        "упрямый" to { s, t -> PhoneEncoder.stubborn(s, t) },
        "простая середина" to { s, _ -> PhoneEncoder.easyBetween(60.0, 70.0 + s % 3) },
        "iPhone" to { _, _ -> PhoneEncoder.exact },
        "iPhone, замеры раз в секунду" to { _, _ -> PhoneEncoder.exact },
    )

    /** iPhone по коду моста: темп отправки не ограничен. Счётчики libsrt теперь свежие каждые 200 мс, раньше были раз в секунду. */
    val iPhone = VoiceRig(paced = false)

    /** Прежний iPhone. Так же будет, если HaishinKit переименует поле с номером сокета, см. SrtStats.swift. */
    val iPhoneSlowStats = VoiceRig(statsEveryMs = 1_000, paced = false)

    fun run(net: VoiceStudy.Net, encoder: (Int, Int) -> PhoneEncoder, maxKbps: Int, startKbps: Int?, seed: Int, rig: VoiceRig = VoiceRig(), trace: ((String) -> Unit)? = null): VoiceResult {
        val config = AbrConfig(minKbps = 800, maxKbps = maxKbps, latencyMs = 1_000, floorKbps = 150, extraKbps = 200, thinExtraKbps = 80)
        val camera = Camera(seed, net.seconds, encoder(seed, net.seconds), net.dark)
        return VoiceModel(net.links(seed), WindowParams(), seed, net.seconds, camera, config, true, rig, trace, startKbps = startKbps ?: config.startKbps).run()
    }

    fun rigOf(kind: String) = when (kind) {
        "iPhone" -> iPhone
        "iPhone, замеры раз в секунду" -> iPhoneSlowStats
        else -> VoiceRig()
    }

    /** сети;через;точку с запятой  кодеры  потолки или потолок@старт  прогонов  потоков */
    @JvmStatic
    fun main(args: Array<String>) {
        System.setOut(java.io.PrintStream(System.out, true, "UTF-8"))
        fun pick(i: Int) = args.getOrElse(i) { "" }.split(";").filter { it.isNotEmpty() }
        val chosen = nets.filterKeys { name -> pick(0).isEmpty() || pick(0).any(name::startsWith) }
        val kinds = encoders.filterKeys { name -> pick(1).isEmpty() || pick(1).any(name::startsWith) }
        val ceilings = pick(2).ifEmpty { listOf("4500", "8000") }
        val seeds = args.getOrElse(3) { "8" }.toInt()
        fun of(ceiling: String) = ceiling.substringBefore('@').toInt() to ceiling.substringAfter('@', "").toIntOrNull()
        if (seeds < 0) {
            val (max, start) = of(ceilings.first())
            run(chosen.values.first(), kinds.values.first(), max, start, -seeds, rigOf(kinds.keys.first()), ::println)
            return
        }
        val pool = Executors.newFixedThreadPool(args.getOrElse(4) { "6" }.toInt())
        println("%-24s %-11s %-10s | %6s %6s | %6s %6s | %6s %6s %6s %6s | %6s %6s %6s %6s %6s".format("сеть", "кодер", "потолок", "видео%", "звук%", "видео", "задано", "стоит", "макс", "тонкий", "битых%", "сниж/м", "очередь", "RTT", "перех", "корот"))
        val jobs = chosen.flatMap { (name, net) ->
            kinds.flatMap { (kind, encoder) ->
                ceilings.map { c ->
                    val (max, start) = of(c)
                    Triple(name, kind, c) to (1..seeds).map { pool.submit(Callable { run(net, encoder, max, start, it, rigOf(kind)) }) }
                }
            }
        }
        for ((key, runs) in jobs) {
            val all = runs.map { it.get() }
            val seconds = nets.getValue(key.first).seconds
            fun m(of: (VoiceResult) -> Double) = all.map(of).average()
            println("%-24s %-11s %-10s | %6.1f %6.1f | %6.0f %6.0f | %6.1f %6.1f %6.1f %6.1f | %6.1f %6.0f %6.0f %6.1f %6.2f".format(
                key.first, key.second, key.third, m { it.videoPercent }, m { it.audio }, m { it.video }, m { it.target },
                m { it.frozen } * seconds / 100, m { it.freezeMax }, m { it.thin } * seconds / 100, m { it.broken }, m { it.cuts }, m { it.queueMs }, m { it.rttMs }, m { it.switches }, m { it.shortSound }))
        }
        pool.shutdown()
    }
}
