package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import n7.bondcast.overlay.InkBounds
import n7.bondcast.overlay.OverlayCanvas
import n7.bondcast.overlay.OverlayPainter
import n7.bondcast.overlay.OverlayPicture
import n7.bondcast.overlay.OverlayRect

/** Каждый знак шириной в шесть десятых кегля: шире настоящих, поэтому и влезает не хуже. */
internal fun measure(text: String, sizePx: Float, @Suppress("UNUSED_PARAMETER") bold: Boolean): Float = text.length * sizePx * 0.6f

/** Запоминает, что и где на нём рисовали. */
internal class FakeCanvas : OverlayCanvas {
    val texts = ArrayList<String>()
    val areas = ArrayList<OverlayRect>()
    var picture: OverlayRect? = null
    var alpha = 0f

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float) =
        drawPicture(picture, left, top, right, bottom, 1f)

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float, alpha: Float) {
        this.picture = OverlayRect(left, top, right, bottom)
        this.alpha = alpha
        texts += (picture as FakePicture).texts
    }

    override fun drawTextCentered(text: String, centerX: Float, y: Float, sizePx: Float, bold: Boolean, color: Int) {
        texts += text
        val half = measure(text, sizePx, bold) / 2
        areas += OverlayRect(centerX - half, y - sizePx, centerX + half, y + sizePx * 0.25f)
    }

    override fun save(): Int = 0
    override fun restoreToCount(count: Int) = Unit
    override fun rotate(degrees: Float, px: Float, py: Float) = Unit
    override fun scale(sx: Float, sy: Float, px: Float, py: Float) = Unit
    override fun fillRect(left: Float, top: Float, right: Float, bottom: Float, color: Int) = Unit
    override fun fillRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int) = Unit
    override fun strokeRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, strokeWidth: Float, color: Int) = Unit
    override fun fillOval(left: Float, top: Float, right: Float, bottom: Float, color: Int) = Unit
    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = measure(text, sizePx, bold)
    override fun inkVerticalBounds(text: String, sizePx: Float, bold: Boolean) = InkBounds(-sizePx, 0f)
}

internal class FakePicture(override val width: Int, override val height: Int, val texts: List<String>) : OverlayPicture

internal class FakePainter : OverlayPainter {
    var breaks = false
    var painted = 0

    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = measure(text, sizePx, bold)

    override fun paint(width: Int, height: Int, draw: (OverlayCanvas) -> Unit): OverlayPicture {
        if (breaks) error("нет памяти")
        painted++
        return FakePicture(width, height, FakeCanvas().also(draw).texts)
    }
}

/** Отдельная от теста область на его виртуальных часах: закрыть в конце, иначе тест ждал бы её вечно. */
internal fun TestScope.ownScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
