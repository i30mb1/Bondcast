package n7.bondcast.alerts

/** Столько текста доната видит и слышит зритель. */
public const val MESSAGE_LIMIT: Int = 200
public const val NAME_LIMIT: Int = 25

/**
 * Чужой текст, который можно показать в эфире и прочитать вслух: без ссылок, мата, невидимых знаков и растянутых букв.
 *
 * Одинаково для сообщения и имени. Пусто — показывать нечего. Числа остаются какими были.
 *
 * @param limit предел длины вместе с многоточием.
 */
public fun cleanText(raw: String, limit: Int): String =
    masked(withoutLinks(visible(raw.take(MAX_RAW)).take(MAX_SEEN).dropLastWhile { it.isHighSurrogate() })).withShortRuns().trim().cutTo(limit)

/** Только то, что видно глазу. Любые пробелы и переносы — один пробел. */
private fun visible(text: String): String = buildString(text.length) {
    var last = 0
    var marks = 0
    var spacing = 0
    var joins = 0
    var tags = 0
    text.forEachCodePoint { code, start, end ->
        val char = text[start]
        val isPair = end - start == 2
        val isKept = when {
            code in TAGS -> tags in 1..MAX_TAGS
            isPair -> code !in HIDDEN_HIGH && MUSIC_CONTROLS.none { code in it }
            char.isWhitespace() || char == BRAILLE_BLANK -> {
                if (isNotEmpty() && last != ' '.code) append(' ')
                last = ' '.code
                false
            }
            // склейка нужна только эмодзи из нескольких знаков, в словах её прячут от фильтров
            code == JOINER -> last.isEmoji() && text.codeAfter(end).isEmoji() && joins++ < MAX_JOINS
            code == EMOJI_STYLE -> last != EMOJI_STYLE && (last.isEmoji() || last.isKeycap())
            char in HIDDEN -> false
            else -> when (char.category) {
                CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.SURROGATE, CharCategory.PRIVATE_USE -> false
                // стопка значков над буквой вылезла бы за карточку
                CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK -> last != 0 && last != ' '.code && marks++ < MAX_MARKS
                CharCategory.COMBINING_SPACING_MARK -> last != 0 && last != ' '.code && spacing++ < MAX_SPACING
                else -> true
            }
        }
        if (!isKept) return@forEachCodePoint
        append(text, start, end)
        if (code in TAGS) tags++ else tags = if (code == BLACK_FLAG) 1 else 0
        if (isPair || !char.isMark()) {
            marks = 0
            spacing = 0
        }
        // начался новый знак, а не следующая часть склеенного
        if (code != JOINER && code != EMOJI_STYLE && !code.isSkin() && last != JOINER) joins = 0
        last = code
    }
}

private fun withoutLinks(text: String): String {
    if (LINKS.none { it.containsMatchIn(text) }) return text
    return LINKS.fold(text) { left, link -> left.replace(link) { if (SENTENCE_END.containsMatchIn(it.value)) it.value else " " } }
        .replace(SPACES, " ")
        // знак, стоявший сразу за ссылкой
        .replace(LONELY_MARK, "$1")
}

/** Не больше трёх одинаковых знаков подряд, кроме цифр: «10000» — это не «1000». Эмодзи из нескольких знаков — один знак. */
private fun String.withShortRuns(): String = buildString(length) {
    var last = ""
    var count = 0
    this@withShortRuns.graphemes().forEach { sign ->
        count = if (sign.equals(last, ignoreCase = true)) count + 1 else 1
        last = sign
        if (count <= MAX_RUN || sign.length == 1 && sign[0].isDigit()) append(sign)
    }
}

private fun String.cutTo(limit: Int): String {
    if (length <= limit) return this
    var end = 0
    for (sign in graphemes()) {
        if (end + sign.length > limit - 1) break
        end += sign.length
    }
    // одно слово длиной во всё сообщение резать всё-таки придётся
    val space = if (this[end] == ' ') end else lastIndexOf(' ', end)
    val cut = if (space >= limit / 2) space else end
    return substring(0, cut).trimEnd { it == ' ' || it in ",.;:-–—" } + "…"
}

private fun Int.isEmoji() = this in 0x2190..0x2BFF || this == EMOJI_STYLE || this in 0x1F000..0x1FAFF

private fun Int.isKeycap() = this in '0'.code..'9'.code || this == '#'.code || this == '*'.code

/** Втрое больше показанного: часть знаков невидимые. */
private const val MAX_RAW = 600

/** С запасом на убранные ссылки. Образцы на злом тексте замедляются вместе с квадратом его длины. */
private const val MAX_SEEN = 300
private const val MAX_RUN = 3
private const val MAX_MARKS = 2

/** Знаки индийских и бирманских слогов: они занимают место сбоку от буквы. */
private const val MAX_SPACING = 3

/** Больше трёх склеек нет ни у одного эмодзи. */
private const val MAX_JOINS = 3

/** Флаг и до шести невидимых знаков за ним. */
private const val MAX_TAGS = 6

private const val JOINER = 0x200D
private const val EMOJI_STYLE = 0xFE0F
private const val BLACK_FLAG = 0x1F3F4
private const val BRAILLE_BLANK = '\u2800'

/** Буквы и значки, у которых нет рисунка. */
private const val HIDDEN = "\u034F\u115F\u1160\u17B4\u17B5\u180B\u180C\u180D\u180F\u3164\uFE00\uFE01\uFE02\uFE0E\uFFA0"

/** Из них собраны флаги Англии, Шотландии и Уэльса; отдельно от флага не видны. */
private val TAGS = 0xE0020..0xE007F
private val HIDDEN_HIGH = 0xE0000..0x10FFFF
private val MUSIC_CONTROLS = listOf(0x1BCA0..0x1BCA3, 0x1D173..0x1D17A)

private val SPACES = Regex(" {2,}")
private val LONELY_MARK = Regex(" ([,.!?;:])")

/** Окончания адресов. Слов, которыми кончаются обычные фразы, здесь нет: точку без пробела ставят многие. */
private const val ZONES = "com|net|org|info|biz|ru|su|рф|ua|by|kz|uz|eu|de|fr|pl|uk|io|ai|gg|tv|app|dev|xyz|site|online|shop|store|club|" +
    "pro|top|vip|fun|live|link|click|icu|bet|casino|game|games|space|website|tech|cc|ws|ly|gl|co|page|blog|wiki|pw|ga|cf|gq|tk|" +
    "cam|porn|xxx|sex|money|cash|cloud|moscow|network|xn--[a-z\\d]+"

/** Окончания, с которых начинают и предложение. «Привет.Top стрим» — просто забыли пробел. */
private const val WORD_LIKE = "Net|Info|App|Online|Shop|Store|Club|Pro|Top|Vip|Fun|Live|Link|Click|Bet|Casino|Game|Games|Space|Website|Tech|" +
    "Page|Blog|Wiki|Cam|Porn|Sex|Money|Cash|Cloud|Moscow|Network|Site"

/** Русское слово и сразу за точкой английское с большой буквы. */
private val SENTENCE_END = Regex("[а-яёіїєґўА-ЯЁІЇЄҐЎ][.](?:$WORD_LIKE)$")

/** А это и слова тоже: адрес — только если дальше путь. */
private const val WORD_ZONES = "me|ме|to|in|is|it|at|be|us|am|my|so|no|la|fm|st|sh|im|id|one|md|lv|lt|ee|cn|gd"

private const val PLACE = "(?<![\\p{L}\\d])(?:[\\p{L}\\d][\\p{L}\\d_-]*[.．。])+"

/** До пробела, но без знака препинания в конце: он от самой фразы. */
private const val REST = "\\S*[^\\s.,!?;:)]"
private const val END = "(?![\\p{L}\\d-])"

private val LINKS = listOf(
    "[a-z][a-z\\d+.-]{1,15}://$REST",
    "(?<!\\p{L})www[.．。]$REST",
    "[\\p{L}\\d._%+-]+@[\\p{L}\\d-]+(?:\\.[\\p{L}\\d-]+)+",
    "(?<![\\d.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![.\\d])(?::\\d+)?(?:/\\S*)?",
    "$PLACE(?:$ZONES)$END(?::\\d+)?(?:[/?#]\\S*)?",
    "$PLACE(?:$WORD_ZONES)/\\S+",
    // «site точка ru», «site (dot) com», «site . com». А «Love it. Net result» — два предложения
    "(?<![\\p{L}\\d])[a-z\\d][a-z\\d-]+(?: ?[(\\[] ?(?:[.]|dot|точка) ?[)\\]] ?| (?:dot|точка) | [.] ?|[.] )(?:com|net(?! \\p{L})|org|ru|рф)$END(?:/\\S*)?",
).map { Regex(it, RegexOption.IGNORE_CASE) }
