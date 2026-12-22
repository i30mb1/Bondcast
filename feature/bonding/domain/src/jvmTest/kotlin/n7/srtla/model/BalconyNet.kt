package n7.srtla.model

/**
 * Эфир 22.12.2026, 13:34:50–13:41:00: телефон унесли на балкон. Wi-Fi то замирает, то едет, а сотовая короткую пачку отдаёт сразу и
 * поэтому кажется быстрой, но долгий поток везёт на 170 кбит/с (13:38:30–13:38:46: 262 пакета за 16 с).
 *
 * Скорости — по телеметрии, раз в секунду. Где очереди не было, настоящий предел неизвестен, там Wi-Fi считаем свободным.
 */
internal object BalconyNet {
    private const val BURST = 8 * 1_360

    /** Wi-Fi по секундам, кроме свободных: с какой секунды и сколько кбит/с. */
    private val wifiKbps: Map<Int, Int> = buildMap {
        fun at(from: Int, vararg kbps: Int) = kbps.forEachIndexed { i, value -> put(from + i, value) }
        at(11, 8_940)
        at(17, 6_100)
        at(19, 0, 1_010)
        at(22, 0, 0)
        at(35, 900)
        at(47, 1_540)
        at(50, 1_510, 1_230)
        at(65, 3_610)
        at(75, 0, 0, 400, 400, 680)
        at(84, 1_490, 1_940)
        at(91, 0, 3_920)
        at(96, 1_380, 380, 0, 0, 120)
        at(102, 0, 0, 0, 0, 260, 190, 160, 200, 470)
        at(153, 5_870)
        at(217, 8_240, 0)
        at(247, 5_830)
        at(294, 5_510, 4_100, 3_900, 570, 400, 0, 0, 0, 240)
        at(306, 600)
        at(311, 750)
        at(315, 0)
        at(317, 2_070)
        at(319, 1_300, 780, 0, 0)
        at(324, 120, 180, 180, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        at(344, 560, 100)
        at(354, 1_010)
        at(356, 0, 0, 0, 0, 0, 100, 280, 100, 100, 100, 100, 100, 100, 100)
    }

    private fun cell(kbps: (Double) -> Double, dead: (Double) -> Boolean = { false }) =
        LinkSpec("cell", 30, 15, 0.001, 60_000, kbps, dead, burstBytes = BURST)

    private fun wifi(kbps: (Double) -> Double = { 20_000.0 }, dead: (Double) -> Boolean = { false }) =
        LinkSpec("wifi", 4, 4, 0.0, 60_000, kbps, dead)

    /** Весь отрезок. Сотовая оживала на минуту дважды и ожила совсем в 13:40:23. */
    val walk = VoiceStudy.Net(370, {
        listOf(
            wifi({ t -> (wifiKbps[t.toInt()] ?: 20_000).toDouble() }),
            cell({ t -> if (t in 144.0..152.0 || t in 274.0..285.0 || t > 333) 1_000.0 else 170.0 }, dead = { t -> t in 2.0..15.0 || t in 307.0..323.0 }),
        )
    })

    /** Момент беды гуляет относительно ключевого кадра и пробы запасной сети. */
    private fun moment(seed: Int) = 50 + kotlin.random.Random(seed * 77 + 3).nextDouble() * 6

    /** 13:38:28: Wi-Fi замер на [seconds] и поехал дальше, ничего не потеряв. */
    fun froze(cellKbps: Int, seconds: Double) = VoiceStudy.Net(90, { seed ->
        val at = moment(seed)
        listOf(wifi({ if (it in at..at + seconds) 0.0 else 20_000.0 }), cell({ cellKbps.toDouble() }))
    })

    /** 13:36:22: Wi-Fi на [seconds] пропал со всем, что ему дали. */
    fun died(cellKbps: Int, seconds: Double) = VoiceStudy.Net(90, { seed ->
        val at = moment(seed)
        listOf(wifi(dead = { it in at..at + seconds }), cell({ cellKbps.toDouble() }))
    })

    /** Сотовая стояла в запасе и ожила за секунду до беды: быстрая она на самом деле, но этого ещё никто не знает. */
    fun woke(cellKbps: Int, seconds: Double, dies: Boolean) = VoiceStudy.Net(90, { seed ->
        val at = moment(seed)
        val trouble = at..at + seconds
        listOf(
            if (dies) wifi(dead = { it in trouble }) else wifi({ if (it in trouble) 0.0 else 20_000.0 }),
            cell({ if (it < at - 1) 60.0 else cellKbps.toDouble() }),
        )
    })

    /** 13:52–14:34: хорошая сеть раз в минуту-полторы срывается на пару секунд. Каждый срыв — пауза перед добавкой, всё длиннее. */
    fun stumbles(kbps: Int) = VoiceStudy.Net(900, { seed ->
        val random = kotlin.random.Random(seed * 53 + 9)
        val troubles = generateSequence(60.0) { it + 60 + random.nextDouble() * 40 }.takeWhile { it < 900 }.map { it..it + 1.5 + random.nextDouble() }.toList()
        listOf(cell({ t -> if (troubles.any { t in it }) 1_500.0 else kbps.toDouble() }))
    })

    val nets: Map<String, VoiceStudy.Net> = buildMap {
        put("балкон", walk)
        put("срывы 15000", stumbles(15_000))
        put("срывы 9000", stumbles(9_000))
        for (kbps in listOf(170, 500, 1_000, 3_000, 10_000)) for (seconds in listOf(1.0, 2.0, 4.0)) {
            put("замер $seconds сот $kbps", froze(kbps, seconds))
            put("пропал $seconds сот $kbps", died(kbps, seconds))
        }
        for (kbps in listOf(1_000, 3_000, 10_000)) for (seconds in listOf(1.0, 4.0, 20.0)) {
            put("ожила $kbps замер $seconds", woke(kbps, seconds, dies = false))
            put("ожила $kbps пропал $seconds", woke(kbps, seconds, dies = true))
        }
    }
}
