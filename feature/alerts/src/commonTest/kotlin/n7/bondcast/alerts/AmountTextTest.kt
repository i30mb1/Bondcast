package n7.bondcast.alerts

import kotlin.test.Test
import kotlin.test.assertEquals

class AmountTextTest {

    private fun check(expected: String, amount: Double, currency: String) = assertEquals(expected.replace(' ', '\u2009'), amountText(amount, currency))

    @Test
    fun `без лишних нулей и с тысячами`() {
        check("500 ₽", 500.0, "RUB")
        check("1 000 ₽", 1000.0, "RUB")
        check("1 234 567 ₽", 1_234_567.0, "RUB")
        check("10,5 $", 10.5, "USD")
        check("10,05 €", 10.05, "EUR")
        check("0,99 $", 0.99, "USD")
        check("1 $", 0.999, "USD")
    }

    @Test
    fun `знак валюты или её код`() {
        check("5 ₴", 5.0, "UAH")
        check("5 ₸", 5.0, "KZT")
        check("5 Br", 5.0, "BYN")
        check("5 PLN", 5.0, "PLN")
        check("5 ₽", 5.0, "rub")
        check("5 EVILC", 5.0, "evil code\n")
        check("5", 5.0, "")
    }

    @Test
    fun `чужие странные числа карточку не ломают`() {
        check("0 ₽", Double.NaN, "RUB")
        check("999 999 999 999 ₽", Double.POSITIVE_INFINITY, "RUB")
        check("999 999 999 999 ₽", 1e300, "RUB")
    }
}
