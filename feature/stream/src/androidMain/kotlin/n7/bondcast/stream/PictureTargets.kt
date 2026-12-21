package n7.bondcast.stream

import android.util.Size
import android.view.Surface
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.Volatile

/**
 * Куда обработчик кадров рисует картинку для эфира, кроме кодера StreamPack.
 *
 * Своим кодерам другого размера кадр рисуется тем же преобразованием, что и штатному: оно в долях кадра, и уменьшенная
 * картинка выходит той же, только мельче. Камера при этом работает как работала, её не перезапускаем.
 *
 * Каждый кадр камеры рисуется ровно в один кодер, [drawTo]. Рисовать в два сразу нельзя: один и тот же кадр вышел бы из
 * обоих с одной меткой времени, и на стыке в эфире оказались бы два кадра на одно время. Новый кодер начинает с
 * ключевого кадра сам, а задержку его запуска (десятки миллисекунд) прячет буфер задержки SRT у приёмника.
 */
internal class PictureTargets {
    /** Куда рисовать вместо штатного кодера: поверхность своего кодера; null — в штатный. Свою сперва добавить через [add]. */
    @Volatile
    var drawTo: Surface? = null

    /** Поверхность штатного кодера: вместо неё и рисуется [drawTo]. null — кодер ещё не подключён. */
    @Volatile
    var mainSurface: Surface? = null
        private set

    /** Размер кадра штатного кодера — от него считается уменьшенный. */
    @Volatile
    var mainSize: Size? = null
        private set

    /** Поверхности своих кодеров, которые обработчику пора подключить. */
    internal val extra = CopyOnWriteArrayList<Surface>()

    /** Просит поток GL обработчика сверить поверхности с [extra]; null — обработчика ещё нет. */
    @Volatile
    internal var wake: (() -> Unit)? = null

    /** Отпущенные, но ещё не снятые в потоке GL поверхности и что сделать после снятия. */
    internal val leaving = CopyOnWriteArrayList<Pair<Surface, () -> Unit>>()

    /** Обработчик подключил кодер StreamPack. */
    internal fun onMain(surface: Surface, size: Size) {
        mainSurface = surface
        mainSize = size
    }

    fun add(surface: Surface) {
        extra.addIfAbsent(surface)
        wake?.invoke()
    }

    /**
     * Перестать рисовать в [surface]. [then] зовётся, когда поток GL её уже не держит: только после этого кодер можно
     * освобождать, иначе рисование упало бы на мёртвой поверхности.
     */
    fun remove(surface: Surface, then: () -> Unit) {
        if (drawTo == surface) drawTo = null
        extra.remove(surface)
        val wake = wake
        if (wake == null) {
            then()
            return
        }
        leaving.add(surface to then)
        wake()
    }
}
