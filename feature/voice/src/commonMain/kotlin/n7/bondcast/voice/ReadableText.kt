package n7.bondcast.voice

/** Спрятанный мат не читаем совсем: ни «звёздочка», ни огрызок слова. */
internal fun String.withoutStars(): String = replace(STARRED, " ").tidy()

/** Голос телефона называет словами то, что компьютер пропускает: эмодзи, сердечки, подчёркивания в никах. */
internal fun String.forPhone(): String = replace(HEART, " ")
    .map { if (it == '_' || it.category in PICTURES && it !in "°№" || it in EMOJI_STYLES) ' ' else it }
    .joinToString("")
    .tidy()

/** Убирает дыры на месте выброшенного и знаки, которым больше нечего разделять. */
private fun String.tidy(): String = replace(SPACES, " ").replace(LONELY_MARK, "$1").trimStart { it in " ,;:" }.trimEnd { it in " ,;:-–—" }

private val STARRED = Regex("[\\p{L}\\d]*\\*{2,}[\\p{L}\\d]*|\\*")
private val HEART = Regex("<3+(?!\\d)")
private val SPACES = Regex("\\s+")
private val LONELY_MARK = Regex(" ([,.!?;:])")

/** Половинки эмодзи, значки и невидимые знаки, которые их склеивают. */
private val PICTURES = setOf(
    CharCategory.SURROGATE, CharCategory.OTHER_SYMBOL, CharCategory.MODIFIER_SYMBOL, CharCategory.FORMAT, CharCategory.ENCLOSING_MARK,
)
private val EMOJI_STYLES = '\uFE00'..'\uFE0F'
