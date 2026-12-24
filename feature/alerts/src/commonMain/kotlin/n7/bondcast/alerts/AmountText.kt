package n7.bondcast.alerts

import kotlin.math.abs
import kotlin.math.roundToLong

/** «1 000 ₽», «10,5 $»: тысячи через тонкий пробел, копейки — только если они есть. */
public fun amountText(amount: Double, currency: String): String {
    val hundredths = hundredthsOf(amount)
    val whole = (abs(hundredths) / 100).toString().reversed().chunked(3).joinToString(THIN_SPACE).reversed()
    val part = (abs(hundredths) % 100).toString().padStart(2, '0').trimEnd('0')
    val number = (if (hundredths < 0) "-" else "") + whole + if (part.isEmpty()) "" else ",$part"
    val code = codeOf(currency)
    return (number + THIN_SPACE + (SIGNS[code] ?: code)).trimEnd()
}

/**
 * «500 рублей», «10,5 доллара»: словами, потому что знаки валют голос телефона читает не всегда. Число остаётся цифрами: в слова его
 * переводят сами голоса.
 */
internal fun amountAloud(amount: Double, currency: String): String {
    val hundredths = hundredthsOf(amount)
    val whole = abs(hundredths) / 100
    val part = (abs(hundredths) % 100).toString().padStart(2, '0').trimEnd('0')
    val code = codeOf(currency)
    val forms = NAMES[code]
    val name = when {
        forms == null -> code
        part.isNotEmpty() -> forms[1]
        whole % 100 in 11..14 -> forms[2]
        whole % 10 == 1L -> forms[0]
        whole % 10 in 2..4 -> forms[1]
        else -> forms[2]
    }
    return "$whole${if (part.isEmpty()) "" else ",$part"} $name".trimEnd()
}

private fun hundredthsOf(amount: Double): Long = if (amount.isNaN()) 0 else (amount.coerceIn(-MAX, MAX) * 100).roundToLong()

/** Код приходит от чужого сервиса: длинный или с посторонними знаками сломал бы карточку. */
private fun codeOf(currency: String): String = currency.filter { it.isLetterOrDigit() }.uppercase().take(MAX_CODE)

private const val THIN_SPACE = "\u2009"
private const val MAX_CODE = 5

/** Больше не бывает, а в Double не хватило бы точности на копейки. */
private const val MAX = 999_999_999_999.0

private val SIGNS = mapOf("RUB" to "₽", "USD" to "$", "EUR" to "€", "UAH" to "₴", "KZT" to "₸", "BYN" to "Br")

/** Один, два, пять. */
private val NAMES = mapOf(
    "RUB" to listOf("рубль", "рубля", "рублей"),
    "USD" to listOf("доллар", "доллара", "долларов"),
    "EUR" to listOf("евро", "евро", "евро"),
    "UAH" to listOf("гривна", "гривны", "гривен"),
    "KZT" to listOf("тенге", "тенге", "тенге"),
    "BYN" to listOf("белорусский рубль", "белорусских рубля", "белорусских рублей"),
)
