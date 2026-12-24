package n7.bondcast.alerts

import kotlin.math.abs
import kotlin.math.roundToLong

/** «1 000 ₽», «10,5 $»: тысячи через тонкий пробел, копейки — только если они есть. */
public fun amountText(amount: Double, currency: String): String {
    val hundredths = if (amount.isNaN()) 0 else (amount.coerceIn(-MAX, MAX) * 100).roundToLong()
    val whole = (abs(hundredths) / 100).toString().reversed().chunked(3).joinToString(THIN_SPACE).reversed()
    val part = (abs(hundredths) % 100).toString().padStart(2, '0').trimEnd('0')
    val number = (if (hundredths < 0) "-" else "") + whole + if (part.isEmpty()) "" else ",$part"
    // код приходит от чужого сервиса: длинный или с посторонними знаками сломал бы карточку
    val code = currency.filter { it.isLetterOrDigit() }.uppercase().take(MAX_CODE)
    return (number + THIN_SPACE + (SIGNS[code] ?: code)).trimEnd()
}

private const val THIN_SPACE = "\u2009"
private const val MAX_CODE = 5

/** Больше не бывает, а в Double не хватило бы точности на копейки. */
private const val MAX = 999_999_999_999.0

private val SIGNS = mapOf("RUB" to "₽", "USD" to "$", "EUR" to "€", "UAH" to "₴", "KZT" to "₸", "BYN" to "Br")
