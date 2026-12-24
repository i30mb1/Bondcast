package n7.bondcast.faces

import n7.bondcast.overlay.OverlayCanvas
import kotlin.math.max
import kotlin.math.min

/**
 * Переносит жидкость на холст. Картинка — только занятая часть сетки: растягивать пустой кадр 1080p на процессоре дорого.
 * Размеры округлены до [STEP] клеток, чтобы картинок было немного и память под них не выделялась каждый кадр.
 */
internal class PictureSheet {

    private val pictures = HashMap<Pair<Int, Int>, Sheet>()

    private class Sheet(val width: Int, val height: Int) {
        val pixels = IntArray(width * height)
        val picture = PixelPicture(width, height)
    }

    fun draw(canvas: OverlayCanvas, field: LiquidField, left: Float, top: Float) {
        if (field.isEmpty) return
        // клетка полей вокруг: у обрезанной по краю капли не было бы сглаживания
        val x = max(0, field.left - 1)
        val y = max(0, field.top - 1)
        val width = rounded(min(field.width, field.right + 1) - x)
        val height = rounded(min(field.height, field.bottom + 1) - y)
        val sheet = pictures.getOrPut(width to height) { Sheet(width, height) }
        field.paint(sheet.pixels, width, height, x, y)
        sheet.picture.write(sheet.pixels)
        // центр клетки стоит на её целой координате, а у картинки — на половине пикселя
        val x0 = left + (x - .5f) * field.cell
        val y0 = top + (y - .5f) * field.cell
        canvas.drawPicture(sheet.picture.picture, x0, y0, x0 + width * field.cell, y0 + height * field.cell)
    }

    private fun rounded(size: Int): Int = (size + STEP - 1) / STEP * STEP

    private companion object {
        const val STEP = 40
    }
}
