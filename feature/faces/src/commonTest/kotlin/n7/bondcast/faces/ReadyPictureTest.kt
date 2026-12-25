package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails

/** Готовые картинки читаются на каждой платформе одинаково. Числа посчитаны отдельно, на Node. */
class ReadyPictureTest {

    @Test
    fun light_of_the_smoke_is_read_whole() = check("smoke-light.bin", 512, 0xe47b11f791a4f6c8uL, 5911918, 5852412, 6279895, 5739696)

    @Test
    fun body_of_the_smoke_is_read_whole() = check("smoke-body.bin", 768, 0xbbcb7289366da67duL, 18970872, 10239725, 24870946, 16483369)

    private fun check(name: String, side: Int, mark: ULong, vararg sums: Long) {
        val picture = ReadyPicture(appFile(name))
        assertEquals(side, picture.width)
        assertEquals(side, picture.height)
        var parts = 1
        while (!picture.fill()) parts++
        assertEquals(8, parts)
        val seen = LongArray(4)
        picture.pixels.forEachIndexed { i, it -> seen[i % 4] += it.toLong() and 0xff }
        assertContentEquals(sums, seen)
        assertEquals(mark, picture.pixels.fold(0xcbf29ce484222325uL) { sum, it -> (sum xor it.toUByte().toULong()) * 0x100000001b3uL })
    }

    @Test
    fun missing_file_says_so() {
        assertFails { appFile("nothing.bin") }
    }
}
