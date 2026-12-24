package n7.bondcast.alerts

/** Знаки, какими их видит человек: эмодзи из нескольких частей и буква со значком над ней — одно целое. */
internal fun String.graphemes(): List<String> {
    val signs = ArrayList<String>(length)
    var begin = 0
    var last = 0
    var isHalfFlag = false
    forEachCodePoint { code, start, _ ->
        val isRegion = code in REGIONS
        val isTogether = last == JOINER || code == JOINER || code == EMOJI_STYLE || code.isSkin() && !last.isSkin() || code in TAGS ||
            code <= 0xFFFF && this[start].isMark() || isRegion && isHalfFlag
        if (!isTogether && start > 0) {
            signs += substring(begin, start)
            begin = start
        }
        isHalfFlag = isRegion && !isHalfFlag
        last = code
    }
    if (begin < length) signs += substring(begin)
    return signs
}

/** @param block код знака и где он в строке. */
internal inline fun String.forEachCodePoint(block: (code: Int, start: Int, end: Int) -> Unit) {
    var at = 0
    while (at < length) {
        val isPair = this[at].isHighSurrogate() && at + 1 < length && this[at + 1].isLowSurrogate()
        val end = if (isPair) at + 2 else at + 1
        block(codeAfter(at), at, end)
        at = end
    }
}

/** Код знака, который начинается в [at]; 0 — строка кончилась. */
internal fun String.codeAfter(at: Int): Int {
    val high = getOrNull(at) ?: return 0
    val low = getOrNull(at + 1)
    return if (high.isHighSurrogate() && low != null && low.isLowSurrogate()) {
        0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00)
    } else {
        high.code
    }
}

internal fun Char.isMark(): Boolean =
    category == CharCategory.NON_SPACING_MARK || category == CharCategory.ENCLOSING_MARK || category == CharCategory.COMBINING_SPACING_MARK

/** Цвет кожи. Второй подряд уже ни к чему не относится и рисуется отдельно. */
internal fun Int.isSkin(): Boolean = this in SKINS

private const val JOINER = 0x200D
private const val EMOJI_STYLE = 0xFE0F
private val SKINS = 0x1F3FB..0x1F3FF
private val REGIONS = 0x1F1E6..0x1F1FF
private val TAGS = 0xE0020..0xE007F
