package n7.srtla.abr

/**
 * Во сколько раз менять шаг подъёма битрейта в зависимости от очереди: пусто — растём смелее, очередь уже копится — еле-еле.
 *
 * Раньше шаг был один и тот же, пока очередь не дойдёт до половины порога [highMs]. На прогулке 20.12.2026 битрейт так и влетал в
 * перегрузку с разгона: очередь за полсекунды вырастала с тридцати миллисекунд до пятисот.
 *
 * [excessMs] — задержка сверх той, что у этой сети бывает всегда: дрожание очередью не считаем.
 */
internal fun raiseCare(excessMs: Double, highMs: Double): Double =
    (FREE * (1 - SLOWDOWN * excessMs / highMs)).coerceIn(LEAST, FREE)

private const val FREE = 1.3
private const val SLOWDOWN = 2.5
private const val LEAST = 0.1
