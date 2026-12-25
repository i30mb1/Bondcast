package n7.bondcast.alerts

import n7.bondcast.overlay.OverlayCanvas
import n7.bondcast.overlay.WHITE
import n7.bondcast.overlay.argb
import kotlin.math.ceil

/** Что написано на карточке: всё уже очищено и переведено. @param amount пусто — сообщение за баллы. @param note вместо сообщения, приглушённо: донат голосовой. */
internal data class CardText(val name: String, val amount: String, val message: String, val note: String = "")

/** Строка на карточке. [center] — середина по горизонтали, [baseline] — на чём стоят буквы. */
public data class CardLine(
    val text: String,
    val center: Float,
    val baseline: Float,
    val width: Float,
    val size: Float,
    val isBold: Boolean,
    val color: Int,
)

/**
 * Карточка доната, разложенная по строкам.
 *
 * Меряем её короткой стороной кадра: тогда она одинаково читается и в вертикальном, и в горизонтальном эфире.
 */
public class DonationCard private constructor(scale: Float, public val width: Int, public val height: Int, public val lines: List<CardLine>) {

    public val border: Float = BORDER * scale
    public val radius: Float = CORNER * scale

    internal fun draw(canvas: OverlayCanvas) {
        val half = border / 2
        canvas.fillRoundRect(half, half, width - half, height - half, radius, BACKGROUND)
        // на тёмной улице плашку видно только по краю
        canvas.strokeRoundRect(half, half, width - half, height - half, radius, border, BORDER_COLOR)
        lines.forEach { canvas.drawTextCentered(it.text, it.center, it.baseline, it.size, it.isBold, it.color) }
    }

    /** Складывает строки сверху вниз. */
    private class Sheet(private val scale: Float, private val measure: (String, Float, Boolean) -> Float) {

        val inner = (MAX_WIDTH - 2 * PAD_X) * scale
        val lines = ArrayList<CardLine>()
        var bottom = PAD_Y * scale
            private set

        fun widthOf(text: String, size: Float, isBold: Boolean) = measure(text, size * scale, isBold)

        fun wrap(text: String, size: Float, isBold: Boolean) = wrapped(text, inner) { widthOf(it, size, isBold) }

        /** Строка с многоточием: дальше текст не поместился. */
        fun cut(row: String, size: Float, isBold: Boolean): String {
            val signs = row.graphemes().toMutableList()
            var short: String
            do {
                signs.removeLastOrNull()
                short = signs.joinToString("").trimEnd() + "…"
            } while (signs.isNotEmpty() && widthOf(short, size, isBold) > inner)
            return short
        }

        fun gap(size: Float) {
            bottom += size * scale
        }

        /** Куски одной строки слева направо. */
        fun row(size: Float, isBold: Boolean, vararg parts: Pair<String, Int>) {
            var left = PAD_X * scale
            parts.forEach { (text, color) ->
                val width = widthOf(text, size, isBold)
                lines += CardLine(text, left + width / 2, bottom + BASELINE * size * scale, width, size * scale, isBold, color)
                left += width + NAME_GAP * scale
            }
            bottom += LINE * size * scale
        }
    }

    public companion object {
        /** @param shortSide короткая сторона кадра, px. @param measure ширина строки: текст, кегль, жирный ли. */
        internal fun of(text: CardText, shortSide: Int, measure: (String, Float, Boolean) -> Float): DonationCard {
            val scale = shortSide / DESIGN_SIDE
            val sheet = Sheet(scale, measure)
            val isOneRow = sheet.widthOf(text.name, TITLE, true) + sheet.widthOf(text.amount, TITLE, true) + NAME_GAP * scale <= sheet.inner
            if (isOneRow) {
                val amount = (text.amount to AMOUNT_COLOR).takeIf { text.amount.isNotEmpty() }
                sheet.row(TITLE, true, *listOfNotNull(text.name to WHITE, amount).toTypedArray())
            } else {
                sheet.wrap(text.name, TITLE, true).take(2).forEach { sheet.row(TITLE, true, it to WHITE) }
                sheet.wrap(text.amount, TITLE, true).take(1).forEach { sheet.row(TITLE, true, it to AMOUNT_COLOR) }
            }
            val body = text.message.ifEmpty { text.note }
            if (body.isNotEmpty()) {
                sheet.gap(BODY_GAP)
                val color = if (text.message.isEmpty()) NOTE_COLOR else WHITE
                val free = (MAX_HEIGHT - PAD_Y) * scale - sheet.bottom
                // чем длиннее сообщение, тем мельче, но не мельче того, что видно с телефона
                val size = BODY_SIZES.firstOrNull { sheet.wrap(body, it, false).size * LINE * it * scale <= free } ?: BODY_SIZES.last()
                val rows = sheet.wrap(body, size, false)
                val fits = (free / (LINE * size * scale)).toInt().coerceAtLeast(1)
                rows.take(fits).forEachIndexed { index, row ->
                    val isCut = index == fits - 1 && rows.size > fits
                    sheet.row(size, false, (if (isCut) sheet.cut(row, size, false) else row) to color)
                }
            }
            val right = sheet.lines.maxOf { it.center + it.width / 2 } + PAD_X * scale
            return DonationCard(
                scale,
                width = ceil(right.coerceIn(MIN_WIDTH * scale, MAX_WIDTH * scale)).toInt(),
                height = ceil(sheet.bottom + PAD_Y * scale).toInt(),
                lines = sheet.lines,
            )
        }

        /** Числа ниже — для кадра с такой короткой стороной. */
        private const val DESIGN_SIDE = 1080f
        private const val MAX_WIDTH = 930f
        private const val MIN_WIDTH = 320f
        private const val MAX_HEIGHT = 486f
        private const val PAD_X = 36f
        private const val PAD_Y = 26f
        private const val TITLE = 46f
        private const val NAME_GAP = 22f
        private const val BODY_GAP = 8f
        private val BODY_SIZES = listOf(42f, 38f, 34f, 30f)

        /** Высота строки и где в ней буквы — в долях кегля. */
        private const val LINE = 1.25f
        private const val BASELINE = 0.95f
        private const val CORNER = 28f
        private const val BORDER = 3f
        public val BACKGROUND: Int = argb(235, 18, 19, 24)
        public val BORDER_COLOR: Int = argb(90, 255, 255, 255)
        private val AMOUNT_COLOR = argb(255, 255, 209, 71)
        private val NOTE_COLOR = argb(255, 190, 194, 204)
    }
}

/** Карточка с сообщением для примера на экране: разложена так же, как в эфире. */
public fun sampleCard(sample: MessageSample, shortSide: Int, measure: (text: String, size: Float, isBold: Boolean) -> Float): DonationCard =
    DonationCard.of(CardText(sample.name, amount = "", sample.text), shortSide, measure)

/** Делит [text] на строки не шире [width]. Слово, которое не влезает целиком, переносит по буквам. */
internal fun wrapped(text: String, width: Float, measure: (String) -> Float): List<String> {
    val rows = ArrayList<String>()
    var row = ""
    for (word in text.split(' ').filter { it.isNotEmpty() }) {
        val longer = if (row.isEmpty()) word else "$row $word"
        if (measure(longer) <= width) {
            row = longer
            continue
        }
        if (row.isNotEmpty()) rows += row
        row = ""
        if (measure(word) <= width) {
            row = word
            continue
        }
        for (sign in word.graphemes()) {
            if (row.isNotEmpty() && measure(row + sign) > width) {
                rows += row
                row = ""
            }
            row += sign
        }
    }
    if (row.isNotEmpty()) rows += row
    return rows
}
