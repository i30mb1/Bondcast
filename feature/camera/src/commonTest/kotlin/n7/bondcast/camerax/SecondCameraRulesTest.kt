package n7.bondcast.camerax

import n7.bondcast.stream.CameraOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecondCameraRulesTest {
    private val main = CameraOption("main", "Осн", isFront = false)
    private val tele = CameraOption("tele", "Теле", isFront = false)
    private val front = CameraOption("front", "Фронт", isFront = true)
    private val wideFront = CameraOption("wideFront", "Фронт шир.", isFront = true)
    private val all = listOf(main, tele, front, wideFront)

    private fun pick(mainId: String, vararg current: String, canPair: (String, String) -> Boolean = { _, _ -> true }) =
        insetFor(mainId, all, current.toList(), canPair)

    @Test
    fun `врезка с другой стороны телефона`() {
        assertEquals("front", pick("main"))
        assertEquals("main", pick("front"))
    }

    @Test
    fun `при смене объектива врезка прежняя`() {
        assertEquals("wideFront", pick("tele", "wideFront", "main"))
    }

    @Test
    fun `камеры меняются местами`() {
        assertEquals("tele", pick("front", "front", "tele"))
    }

    @Test
    fun `пара которая вместе не работает не берётся`() {
        assertEquals("wideFront", pick("tele", "front") { _, inset -> inset != "front" })
        assertNull(pick("tele") { _, _ -> false })
        assertNull(pick("нет такой"))
    }

    @Test
    fun `врезка 16 на 9 с чётными сторонами при любом размере`() {
        for ((width, height) in listOf(1920 to 1080, 1280 to 720, 960 to 540)) {
            for (step in 0..100) {
                val layout = PipLayout(offsetX = step / 100f, offsetY = 1f - step / 100f, scale = step / 100f)
                val rect = layout.insetRect(width, height)
                assertEquals(rect.width * 9, rect.height * 16, "$rect")
                assertTrue(listOf(rect.left, rect.top, rect.width, rect.height).all { it % 2 == 0 && it >= 0 }, "$rect")
                assertTrue(rect.left + rect.width <= width && rect.top + rect.height <= height, "$rect в ${width}x$height")
            }
        }
    }

    @Test
    fun `обычная врезка 544 на 306 в полном кадре`() {
        val rect = PipLayout().insetRect(1920, 1080)
        assertEquals(544 to 306, rect.width to rect.height)
        assertEquals(352 to 198, PipLayout().insetRect(1280, 720).let { it.width to it.height })
    }

    @Test
    fun `место ограничивается по итоговому размеру врезки`() {
        assertEquals(PipLayout(0.5f, 0.5f, 0.5f), PipLayout(0.9f, 0.9f, 3f).coerced())
        assertEquals(PipLayout(0.85f, 0f, 0.15f), PipLayout(1f, -1f, 0f).coerced())
    }

    @Test
    fun `зеркалим только чистый кадр фронтальной камеры`() {
        assertTrue(mirrorsPreview(mainIsFront = true, insetShown = false, overlayShown = false))
        assertFalse(mirrorsPreview(mainIsFront = true, insetShown = true, overlayShown = false))
        assertFalse(mirrorsPreview(mainIsFront = true, insetShown = false, overlayShown = true))
        assertFalse(mirrorsPreview(mainIsFront = false, insetShown = false, overlayShown = false))
    }

    @Test
    fun `мемы и донаты переворачивают картинку один раз за эфир`() {
        val mirror = PreviewMirror()
        fun isOn(overlay: Boolean, onAir: Boolean, inset: Boolean = false, front: Boolean = true) = mirror.isOn(front, inset, overlay, onAir)
        assertTrue(isOn(overlay = false, onAir = true))
        assertFalse(isOn(overlay = true, onAir = true))
        assertFalse(isOn(overlay = false, onAir = true))
        // сменили камеру и вернулись — эфир тот же
        assertFalse(isOn(overlay = false, onAir = true, front = false))
        assertFalse(isOn(overlay = false, onAir = true))
        assertTrue(isOn(overlay = false, onAir = false))
        assertTrue(isOn(overlay = false, onAir = true))
        // врезку включают и убирают рукой: память ей не нужна
        assertFalse(isOn(overlay = false, onAir = true, inset = true))
        assertTrue(isOn(overlay = false, onAir = true))
    }

    @Test
    fun `вне эфира картинка снова зеркальная, как только мем ушёл`() {
        val mirror = PreviewMirror()
        assertFalse(mirror.isOn(mainIsFront = true, insetShown = false, overlayShown = true, onAir = false))
        assertTrue(mirror.isOn(mainIsFront = true, insetShown = false, overlayShown = false, onAir = false))
    }
}
