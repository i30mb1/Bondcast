package n7.bondcast.stream

/** Какой картинку получают зрители. [bars] — сколько делений полоски горит. */
public enum class ViewerPicture(public val bars: Int) {
    /** Связи нет, картинка не идёт. */
    NONE(0),
    AWFUL(1),
    BLURRY(2),
    FAIR(3),
    GOOD(4),
    GREAT(5),
}

/**
 * Картинка у зрителей по битрейту видео, который сеть сейчас тянет.
 *
 * Нижняя граница [ViewerPicture.FAIR] — та же, с которой связь считается слабой ([WeakLink]): полоска и заголовок окна не
 * спорят. Верх — по замеру 20.12.2026 (`docs/auto-quality-plan.md`): на тряской улице 3500 кбит/с дают VMAF 68, 4500 — 70, 8000 —
 * 76, дальше заметно лучше уже не становится.
 */
internal fun viewerPicture(videoKbps: Int, weak: Boolean): ViewerPicture {
    val byRate = when {
        videoKbps < 500 -> ViewerPicture.AWFUL
        videoKbps < WeakLink.SQUEEZED_KBPS -> ViewerPicture.BLURRY
        videoKbps < 2_200 -> ViewerPicture.FAIR
        videoKbps < 4_000 -> ViewerPicture.GOOD
        else -> ViewerPicture.GREAT
    }
    // битрейт ещё высокий, а данные уже копятся и выбрасываются: у зрителя картинка рвётся
    return if (weak) minOf(byRate, ViewerPicture.BLURRY) else byRate
}

/**
 * Полоска без дрожи: автобитрейт качается каждую секунду, а человеку нужно решить, отойти ли ему. Вниз — через [DOWN_SECONDS],
 * чтобы успеть, вверх — через [UP_SECONDS].
 */
internal class SteadyPicture {

    private var shown: ViewerPicture? = null
    private var below = 0
    private var above = 0

    /** Раз в секунду. @param now null — замеров нет, и сказать о картинке нечего. */
    fun update(now: ViewerPicture?): ViewerPicture? {
        val last = shown
        if (now == null || last == null || now == ViewerPicture.NONE || last == ViewerPicture.NONE) return show(now)
        below = if (now < last) below + 1 else 0
        above = if (now > last) above + 1 else 0
        return if (below >= DOWN_SECONDS || above >= UP_SECONDS) show(now) else last
    }

    private fun show(now: ViewerPicture?): ViewerPicture? {
        shown = now
        below = 0
        above = 0
        return now
    }

    private companion object {
        const val DOWN_SECONDS = 2
        const val UP_SECONDS = 4
    }
}
