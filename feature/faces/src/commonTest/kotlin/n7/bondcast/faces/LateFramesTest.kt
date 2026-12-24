package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals

class LateFramesTest {

    private val late = LateFrames()
    private var timeNs = 1_000_000_000L

    private fun before(vararg gapsMs: Int) = gapsMs.forEach {
        timeNs += it * MS
        late.before(timeNs)
    }

    private fun during(frames: Int, gapMs: Int, isBehind: Boolean = false, tookMs: Int = 5) = repeat(frames) {
        timeNs += gapMs * MS
        late.during(timeNs, isBehind, tookMs * MS)
    }

    @Test
    fun `ровные кадры не опаздывают даже при полном видеочипе`() {
        before(*IntArray(10) { 33 })
        during(100, gapMs = 33, isBehind = true)
        assertEquals(0, late.count)
    }

    @Test
    fun `видеочип не успел — кадр потерян`() {
        before(*IntArray(10) { 33 })
        during(12, gapMs = 66, isBehind = true)
        assertEquals(12, late.count)
    }

    @Test
    fun `процессор не успел — тоже`() {
        before(*IntArray(10) { 33 })
        during(3, gapMs = 66, tookMs = 50)
        assertEquals(3, late.count)
    }

    @Test
    fun `стемнело и камера снимает реже — телефон не виноват`() {
        before(*IntArray(10) { 33 })
        during(50, gapMs = 66)
        assertEquals(0, late.count)
    }

    @Test
    fun `сборка шейдеров обычный промежуток не портит`() {
        before(33, 33, 200, 33, 90, 33, 33, 120, 33, 33)
        during(5, gapMs = 66, isBehind = true)
        assertEquals(5, late.count)
    }

    @Test
    fun `второй показ начинается сразу и помнит обычный промежуток`() {
        before(*IntArray(10) { 33 })
        late.restart()
        before(33, 33)
        during(4, gapMs = 66, isBehind = true)
        assertEquals(4, late.count)
    }

    @Test
    fun `мерить не по чему — не судим`() {
        before(33, 33)
        during(50, gapMs = 100, isBehind = true)
        assertEquals(0, late.count)
    }

    private companion object {
        const val MS = 1_000_000L
    }
}
