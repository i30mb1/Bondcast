package n7.bondcast.alerts

/**
 * Матерные корни — звёздочками. Понимает подмену букв похожими («xyй», «пи3да», «sh1t»), растянутые буквы и знаки внутри слова
 * («х.у.й», «б л я»). Обычные слова с тем же сочетанием букв («хлеб», «страховка», «рубля») не трогает: почти каждый корень
 * ищем только в начале слова или после известной приставки.
 */
internal fun masked(text: String): String {
    val letters = Letters(text)
    val bad = whole(letters) + broken(letters)
    if (bad.isEmpty()) return text
    return buildString(text.length) {
        var at = 0
        bad.sortedBy { it.first }.forEach { range ->
            if (range.first < at) {
                at = maxOf(at, range.last + 1)
                return@forEach
            }
            append(text, at, range.first)
            append(STARS)
            at = range.last + 1
        }
        if (at < text.length) append(text, at, text.length)
    }
}

/**
 * Буквы [text] без значков над ними, строчные и подряд не больше [MAX_SAME] одинаковых: на длинном ряду «p» образцы с двумя
 * похожими буквами рядом считали бы минуту. @property origin где каждая стояла.
 */
private class Letters(private val text: String) {
    val folded: String
    val origin: IntArray

    init {
        val shown = text.indices.filter { !text[it].isMark() }
        val kept = ArrayList<Int>(shown.size)
        folded = buildString(shown.size) {
            var same = 0
            shown.forEachIndexed { number, at ->
                val char = if (text[at] == '!' && !isBeforeLetter(shown, number)) ONLY_MARK else fold(text[at])
                same = if (char == lastOrNull()) same + 1 else 1
                if (same > MAX_SAME && char.isLetterOrDigit()) return@forEachIndexed
                append(char)
                kept += at
            }
        }
        origin = kept.toIntArray()
    }

    fun original(at: Int): Char = text[origin[at]]

    /** Вместе со значками, которые стоят над последней буквой. */
    fun range(first: Int, last: Int): IntRange = origin[first] until (origin.getOrNull(last + 1) ?: text.length)

    /** «!» в конце слова — просто знак: «Привет, Ху!». Буквой он бывает только внутри: «п!зда». */
    private fun isBeforeLetter(shown: List<Int>, number: Int): Boolean {
        var next = number
        while (next < shown.size && text[shown[next]] == '!') next++
        return next < shown.size && text[shown[next]].isLetter()
    }

    private fun fold(char: Char): Char {
        // латиница во всю ширину иероглифа
        val plain = if (char in '\uFF01'..'\uFF5E') char - 0xFEE0 else char
        val small = plain.lowercaseChar()
        val accent = ACCENTED.indexOf(small)
        return if (accent >= 0) PLAIN[accent] else small
    }

    private companion object {
        const val ACCENTED = "áàâäãåéèêëíìîïóòôöõúùûüýÿñçοαρχυ"
        const val PLAIN = "aaaaaaeeeeiiiiooooouuuuyyncoapxy"
    }
}

private fun whole(letters: Letters): List<IntRange> = ROOTS.flatMap { root ->
    root.findAll(letters.folded).filter { root.isReal(it, letters.folded) }.map { letters.range(it.rootStart, it.range.last) }
}

/** Слова, разбитые знаками. Проверяем каждую склейку, у которой корень начинается с её первой буквы и проходит через разрыв. */
private fun broken(letters: Letters): List<IntRange> {
    val pieces = PIECE.findAll(letters.folded).map { it.range }.toList()
    val found = ArrayList<IntRange>()
    for (first in pieces.indices) {
        val glued = StringBuilder(letters.folded.substring(pieces[first]))
        val origin = pieces[first].toMutableList()
        val firstLength = glued.length
        var spaces = 0
        for (next in first + 1..minOf(pieces.lastIndex, first + MAX_PIECES)) {
            when (letters.joint(pieces[next - 1], pieces[next])) {
                Joint.NONE -> break
                Joint.SPACE -> spaces++
                Joint.SIGN -> Unit
            }
            glued.append(letters.folded, pieces[next].first, pieces[next].last + 1)
            origin += pieces[next]
            // два отдельных слова по букве — ещё не слово по буквам
            if (spaces > 0 && next - first < 2) continue
            for (root in ROOTS) {
                val match = root.matchAt(glued, 0)?.takeIf { root.isReal(it, glued) } ?: continue
                if (match.range.last < firstLength) continue
                val isLong = match.value.count { it.isLetterOrDigit() } >= MIN_GLUED
                if (isLong || letters.isSpelled(match, glued, pieces.subList(first, next + 1))) found += letters.range(origin[match.rootStart], origin[match.range.last])
            }
        }
    }
    return found
}

/**
 * Короткий корень, «е б а т ь», — только если по буквам написан и он, и буква за ним. Иначе матом стали бы «е-бизнес» и «е-банк».
 */
private fun Letters.isSpelled(match: MatchResult, glued: CharSequence, pieces: List<IntRange>): Boolean =
    match.value.all { it.isLetter() } && glued.getOrNull(match.range.last + 1)?.isLetter() == true && pieces.all { isOneLetter(it) }

private enum class Joint { NONE, SIGN, SPACE }

private fun Letters.joint(left: IntRange, right: IntRange): Joint {
    val gap = folded.substring(left.last + 1, right.first)
    val isSingle = isOneLetter(left) && isOneLetter(right)
    return when {
        ' ' in gap -> if (isSingle && gap == " ") Joint.SPACE else Joint.NONE
        gap.length > MAX_GAP -> Joint.NONE
        // инициалы: «Е.Баженов»
        gap == "." && left.first == left.last && right.last - right.first >= 2 &&
            original(right.first).isUpperCase() && original(right.first + 1).isLowerCase() -> Joint.NONE
        else -> Joint.SIGN
    }
}

/** Одна буква, пусть и растянутая. */
private fun Letters.isOneLetter(piece: IntRange): Boolean = piece.all { folded[it] == folded[piece.first] }

/** @property alphabet в найденном должна быть хоть одна его буква: у русских корней — русская, у английских — латинская. */
internal class Root(alphabet: String, prefix: String, body: String, private val looksLike: Map<Char, String>) {

    private val alphabet = alphabet.toSet()

    /** Первая группа — приставка: она остаётся. */
    val pattern = Regex("(${expand(prefix)})${expand(body)}")

    private val onlyAtStart = prefix.startsWith('<')
    private val firstLetters: Set<Char> = starts(prefix + body).flatMap { looksLike[it].orEmpty().ifEmpty { it.toString() }.toList() }.toSet()

    /**
     * То же, что [Regex.findAll], но образец примеряем только там, где он может начаться. На iPhone образцы раз в сто медленнее,
     * чем на Android, и злой текст держал бы очередь секундами.
     */
    fun findAll(text: String): List<MatchResult> {
        val found = ArrayList<MatchResult>()
        var at = 0
        while (at < text.length) {
            val match = matchAt(text, at)
            if (match != null) found += match
            at = if (match == null) at + 1 else match.range.last + 1
        }
        return found
    }

    fun matchAt(text: CharSequence, at: Int): MatchResult? =
        if (text[at] !in firstLetters || onlyAtStart && at > 0 && text[at - 1].isLetter()) null else pattern.matchAt(text, at)

    /** С каких букв образца может начаться найденное. */
    private fun starts(pattern: String): Set<Char> {
        val rest = pattern.removePrefix("<")
        val (first, end) = when {
            rest.isEmpty() -> return emptySet()
            rest.startsWith("(?:") -> rest.indexOf(')').let { end -> rest.substring(3, end).split('|').flatMap(::starts) to end + 1 }
            rest[0] == '[' -> rest.indexOf(']').let { end -> rest.substring(1, end).toList() to end + 1 }
            else -> listOf(rest[0]) to 1
        }
        return first.toSet() + if (rest.getOrNull(end) == '?') starts(rest.substring(end + 1)) else emptySet()
    }

    /** Марка машины «Е61» — не слово. Смотрим и на следующий знак: у «e6ать» сам корень наполовину из цифр. */
    fun isReal(match: MatchResult, text: CharSequence): Boolean {
        val word = text.substring(match.rootStart, minOf(match.range.last + 2, text.length))
        return word.any { it in alphabet } && word.count { it.isLetter() } >= 2
    }

    /** Каждая буква образца — любая похожая и сколько угодно раз. */
    private fun expand(pattern: String): String = buildString {
        var at = 0
        while (at < pattern.length) {
            val char = pattern[at]
            when {
                char == '<' -> append(NOT_AFTER_LETTER)
                char == '>' -> append(NOT_BEFORE_LETTER)
                char == '[' -> {
                    val end = pattern.indexOf(']', at)
                    append(oneOf(pattern.substring(at + 1, end)))
                    at = end + stretch(pattern.getOrNull(end + 1))
                }
                char in looksLike -> {
                    append(oneOf(char.toString()))
                    at += stretch(pattern.getOrNull(at + 1))
                }
                else -> append(char)
            }
            at++
        }
    }

    /** Сколько знаков образца после буквы уже учтено: свой счётчик у неё может быть. */
    private fun StringBuilder.stretch(next: Char?): Int = when (next) {
        '?' -> 1.also { append('*') }
        '{' -> 0
        else -> 0.also { append('+') }
    }

    private fun oneOf(letters: String): String =
        letters.flatMap { looksLike[it].orEmpty().ifEmpty { it.toString() }.toList() }.distinct().joinToString("", "[", "]") { if (it.isLetterOrDigit()) "$it" else "\\$it" }
}

private val MatchResult.rootStart: Int get() = range.first + groupValues[1].length

internal const val STARS = "***"
private const val MAX_PIECES = 12
private const val MAX_GAP = 3
private const val MIN_GLUED = 3
private const val MAX_SAME = 3

/** Знак, которого нет ни в одном образце. */
private const val ONLY_MARK = ','
private const val NOT_AFTER_LETTER = "(?<!\\p{L})"
private const val NOT_BEFORE_LETTER = "(?!\\p{L})"

/** Буквы, цифры и знаки, которыми их подменяют. */
private val PIECE = Regex("[\\p{L}\\d\\@\\$\\!]+")

private const val RUSSIAN = "абвгдеёжзийклмнопрстуфхцчшщъыьэюяіїєў"
private const val LATIN = "abcdefghijklmnopqrstuvwxyz"

/** Чем подменяют русские буквы: похожими и теми, что стоят в транслите. */
private val RUSSIAN_LIKE: Map<Char, String> = RUSSIAN.associateWith { it.toString() } + mapOf(
    'а' to "аa@", 'б' to "бb6", 'г' to "гgr", 'д' to "дdg", 'е' to "еёєe", 'з' to "зz3", 'и' to "иіїi1u!", 'й' to "йijy", 'к' to "кk",
    'л' to "лl", 'м' to "мm", 'н' to "нnh", 'о' to "оo0", 'п' to "пpn", 'р' to "рpr", 'с' to "сcs$", 'т' to "тt", 'у' to "уyuў",
    'х' to "хxh", 'ч' to "ч4", 'ш' to "шw", 'ь' to "ьъb", 'э' to "эe",
)

private val LATIN_LIKE: Map<Char, String> = LATIN.associateWith { it.toString() } + mapOf(
    'a' to "aа@4", 'b' to "bв8", 'c' to "cс(", 'e' to "eеё3", 'h' to "hн", 'i' to "iіl1!", 'k' to "kк", 'l' to "l1", 'n' to "nп", 'o' to "oо0",
    'p' to "pр", 's' to "s$5", 't' to "tт7", 'u' to "uvц", 'x' to "xх", 'y' to "yу",
)

/** Образцы: `<` и `>` — начало и конец слова, буква — любая похожая и растянутая. */
internal val ROOTS: List<Root> = listOf(
    "<(?:на|по|о|а|до|ни|за|от|ото|при|вы|пере|не|об|обо|рас|раз|под|без|с|одно)?" to "ху[йяеюи]",
    "" to "ху(?:йн|яр)",
    "<" to "хули>",
    // «Ебург» и «ебитда» — не мат
    "<" to "еб(?!ург|ук|итд)(?=[аеиуылнш])",
    "<" to "ебош",
    "<" to "[её]б(?=т|>)",
    "<" to "йоб(?=[аун])",
    "(?:за|вы|на|по|до|у|при|пере|не|про)" to "еб",
    "[ъь]" to "еб",
    // «двоеборье» и «двоебрачие» — не мат
    "о" to "еб(?=[аеиуылн]|о(?!р)|>)",
    "<д[оа]лб[оа]" to "еб",
    "<(?:за|ви|на|по|до)?" to "їб(?=[аеиу])",
    // «бляха», «бляшка» и «бляск» — не мат
    "<" to "бля(?:[тдц]ь?|>)",
    "" to "бляд",
    "" to "п[иеы]з[дж]",
    "" to "3[.,]?14з?д",
    "" to "муд(?:а[кч]|ил|ло|озв|ень)",
    // «лапидарный» — не мат
    "<(?:рас|за|с|о)?" to "пид[оа]р",
    "<" to "пидр",
    "<" to "педик(?=(?:и|а|у|ов|ом|ам)?>)",
    "<" to "педер[аи]ст",
    "" to "г[ао]ндон",
    "<" to "залуп",
    // «мандат», «мандарин» и «команда» — не мат
    "<" to "манд(?:а|ы|е|у|ой|ень)>",
    "<" to "мандавош",
    "<" to "сук(?:а|и|у|е|ой|ам|ами|ин|ина|ины|ину)>",
    "<" to "суч(?:ка|ки|ку|ара|ары|ий|ья|ье)>",
    "" to "шлюх",
    "<(?:по|вз|за|на|от|об|с|вы)?" to "дроч",
    "<" to "ниг{2,}(?:ер|а)",
).map { (prefix, body) -> Root(RUSSIAN, prefix, body, RUSSIAN_LIKE) } + listOf(
    "" to "fuck",
    "<" to "(?:fcuk|phuck)",
    // «Fukuoka» и «Fukuda» — не мат
    "<" to "fuk(?=(?:s|ed|er|ers|in|ing|off|you)?>)",
    // «Matsushita» и «shiitake» — не мат
    "<(?:bull|horse|dip|holy|dog)?" to "shit(?=(?:s|y|ed|ing|er|head|hole|face|show|load|storm|bag|post|posting)?>)",
    "<" to "cunt(?=(?:s|y|ing|face)?>)",
    "" to "bitch",
    "" to "asshole",
    "<" to "dick(?=(?:s|head|heads)?>)",
    "<" to "cock(?=s?>)",
    "" to "cocksuck",
    "<" to "puss(?:y|ies)>",
    "<" to "nig{2,}(?:er|ah|az|a)(?=s?>)",
    "<" to "fag(?:ot)?(?=s?>)",
    "<" to "whore(?=s?>)",
    "<" to "slut(?=(?:s|y)?>)",
    "<" to "wank(?=(?:s|er|ers|ing)?>)",
    "<" to "twat(?=s?>)",
    // транслит
    "<(?:na|po|ni|o|a|do)?" to "hu[yj](?=(?:a|ya|nya|nia|lo|ovo|em|om)?>)",
    "<(?:na|po|ni)" to "hui",
    "<(?:na|po|ni)?" to "xu[yij]>",
    "" to "pizd",
    "" to "bl(?:ya|ia|ja)[dt]",
    "<" to "blya>",
    "<(?:za|na|po|do|vy|u)?" to "eba(?=(?:t|l|lo|nut|n|ny|nyy|niy|naya)>)",
    "<" to "mudak",
    "<" to "pid[oa]r",
    "<" to "(?:suka|cyka)>",
).map { (prefix, body) -> Root(LATIN, prefix, body, LATIN_LIKE) }
