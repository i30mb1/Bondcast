package n7.srtla.abr

/**
 * Лестница разрешений: на слабой сети кадр меньше, а сервер (воркер улучшения, Maxine VSR HIGH) доводит его до 1080p.
 *
 * Квадраты и мыло у зрителя — от бит на пиксель. Замер 21.12.2026 на кодере телефона (A024, c2.qti.hevc, CBR, 24 к/с),
 * VMAF NEG у зрителя после OBS: 1080p лучше 720p с Maxine, пока кодер не упирается в потолок квантователя (QP 51). Кривые
 * пересекаются на 280 (детальный фасад), 430 (тусклая комната) и 690 кбит/с (бегущий асфальт с тряской); ниже 220 — ещё и
 * 960×540: там у 720p кончаются биты, +2…+11 NEG. 854×480 не лучше 540p нигде, его нет.
 *
 * Главное же — у дна. Ниже ~220–310 кбит/с 1080p не опускается: заказ 150 даёт 217–309, на ходу и 350, и сеть, которая не
 * несёт и дна, захлёбывается вместе со звуком. 720p и 540p держат 150. В модели на прогулках 19–20.12.2026 (`LadderModelTest`)
 * так звука доходит на 3–7 % больше, битых секунд на 20–35 меньше, а NEG в те же секунды ниже на 2–4: перебор 1080p давал
 * картинке больше бит, только доходили они не всегда. На хорошей сети лестница кадр не трогает.
 *
 * Смена разрешения на телефоне стоит один кадр (41,7 мс), но в OBS переход между 1080p и улучшенным потоком даёт 0,15–0,36 с
 * тишины. Поэтому вниз — когда сеть держится плохо несколько секунд или уже забита, а наверх — после хорошей полосы.
 */
public interface ResolutionLadder {
    /** Высота кадра, которую держать сейчас. */
    public val height: Int

    /**
     * @param targetKbps битрейт видео, заданный кодеру сейчас (цель автобитрейта после всех пределов)
     * @param queueMs очередь в линках бондинга: пока она есть, сеть занята, и наверх не идём
     * @return [height] после этого замера
     */
    public fun onSample(nowNanos: Long, targetKbps: Int, queueMs: Int): Int

    /** Новое соединение: эфир начинается с полного кадра, как автобитрейт — с начального битрейта. */
    public fun reset()
}

/** Лестница новичка: 1080 → 720 → 540. Пороги — для [fps] кадров в секунду, бит на кадр те же, что в замере на 24. */
public fun resolutionLadder(fps: Int, log: (String) -> Unit = {}): ResolutionLadder =
    ResolutionLadderWithLogging(ResolutionLadderImpl(LadderGap.auto(fps)), log)

/**
 * Промежуток между соседними ступенями: [upper] и [lower] — высоты кадра.
 *
 * @param downBelowKbps цель ниже этого [LadderTiming.downHoldNanos] подряд — вниз
 * @param upFromKbps цель не ниже этого [LadderTiming.upHoldNanos] подряд и без очереди — наверх
 * @param rushAtOrBelowKbps цель не выше этого [LadderTiming.rushHoldNanos] — вниз сразу: [upper] столько не держит и
 * заливает сеть; 0 — такого нет
 */
public data class LadderGap(
    val upper: Int,
    val lower: Int,
    val downBelowKbps: Int,
    val upFromKbps: Int,
    val rushAtOrBelowKbps: Int = 0,
) {
    init {
        require(lower < upper && downBelowKbps < upFromKbps && rushAtOrBelowKbps < downBelowKbps)
    }

    private fun scaled(share: Double) = LadderGap(
        upper,
        lower,
        (downBelowKbps * share).toInt(),
        (upFromKbps * share).toInt(),
        (rushAtOrBelowKbps * share).toInt(),
    )

    public companion object {
        /** Частота замера: на ней пороги и считались. */
        public const val MEASURED_FPS: Int = 24

        /**
         * 1080 ↔ 720: вниз ниже 300, наверх от 400. Между ними три сцены спорят: фасаду на 720 хуже до −6,9 NEG, асфальту и
         * комнате лучше на +0,8…+4,9, в среднем почти поровну — это и есть запас против скачков. Старые пороги 1100/2000 (симуляция
         * на NVENC) на настоящем кодере стоили бы 2–15 NEG.
         *
         * 720 ↔ 540: вниз ниже 220, наверх от 300. На 150–200 кбит/с 540 впереди на +2…+11, выше 250 — уже позади на фасаде.
         */
        public fun auto(fps: Int): List<LadderGap> {
            val share = fps.coerceAtLeast(1).toDouble() / MEASURED_FPS
            return listOf(
                LadderGap(upper = 1_080, lower = 720, downBelowKbps = 300, upFromKbps = 400, rushAtOrBelowKbps = 200),
                LadderGap(upper = 720, lower = 540, downBelowKbps = 220, upFromKbps = 300),
            ).map { it.scaled(share) }
        }
    }
}

/** Сколько условие должно держаться, прежде чем менять ступень. */
public data class LadderTiming(
    val downHoldNanos: Long = 4_000_000_000L,
    val rushHoldNanos: Long = 1_000_000_000L,
    /**
     * Рывок вниз — только когда в линках уже очередь не меньше этой: перебор 1080p сеть и правда не несёт. Без этого условия
     * автобитрейт, на секунду нырнувший на дно, на прогулках «застрявшая» и «с пилой» менял кадр вдвое чаще, а зритель терял.
     */
    val rushQueueMs: Int = 500,
    val upHoldNanos: Long = 15_000_000_000L,
    /** Очередь в линках не меньше этой — сеть занята, отсчёт подъёма начинается заново. */
    val upQueueMs: Int = 400,
    /** Цель больше чем во столько раз выше порога подъёма — наверх уже через [upQuickHoldNanos]: на полном кадре зритель там теряет больше всего. */
    val upQuickShare: Double = 2.0,
    val upQuickHoldNanos: Long = 5_000_000_000L,
    /**
     * Цель снизилась — отсчёт подъёма заново. Автобитрейт сбавляет по rtt и буферу отправки раньше, чем растёт очередь в линках:
     * без этого на эмуляторе 21.12.2026 кадр ушёл 720 → 1080 через 0,35 с после сброса 1004 → 800 при rtt 305 и через 2 с вернулся.
     */
    val upCalmNeedsSteadyTarget: Boolean = true,
)
