package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

/** Обычный кадр — число, тонкий того же куска звука — байт с тем же числом. */
class ThinSwapTest {

    private val swap = ThinSwap<Int>()
    private val sent = ArrayList<String>()
    private var next = 0

    private fun full(count: Int = 1) = repeat(count) {
        for (out in swap.onFull(next++)) sent.add(out.thin?.let { "т${it.single()}" } ?: "${out.frame}")
    }

    private fun thin(vararg numbers: Int) = numbers.forEach { swap.onThin(it.toLong(), byteArrayOf(it.toByte())) }

    private fun assertSent(expected: String) = assertEquals(expected, sent.joinToString(" "))

    @Test
    fun `без тонкого звука кадры идут сразу`() {
        full(3)
        assertSent("0 1 2")
    }

    @Test
    fun `переход в обе стороны без пропусков и повторов`() {
        full(2)
        swap.useFrom(4)
        // разгон второго кодера не нужен
        thin(2, 3)
        full(2)
        thin(4)
        full()
        // опоздал: кадр ждёт его
        full()
        thin(5, 6)
        full()
        swap.useFrom(null)
        full(2)
        assertSent("0 1 2 3 т4 т5 т6 7 8")
    }

    @Test
    fun `выключили пока кадры ждали`() {
        swap.useFrom(1)
        full(3)
        assertSent("0")
        swap.useFrom(null)
        full()
        assertSent("0 1 2 3")
    }

    @Test
    fun `второй кодер молчит — звук идёт обычный`() {
        swap.useFrom(0)
        full(10)
        assertSent("0 1 2 3")
        full(10)
        assertEquals((0..13).toList(), sent.map(String::toInt))
    }

    @Test
    fun `второй кодер пропустил кадр`() {
        swap.useFrom(0)
        thin(0, 2)
        full(3)
        assertSent("т0 1 т2")
    }

    @Test
    fun `новый эфир считает заново`() {
        swap.useFrom(0)
        full(2)
        assertEquals(listOf(0, 1), swap.reset())
        next = 0
        full(2)
        assertSent("0 1")
    }
}
