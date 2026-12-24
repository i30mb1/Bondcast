package n7.bondcast.overlay

import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import platform.CoreFoundation.CFAttributedStringRef
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGContextAddPath
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextFillEllipseInRect
import platform.CoreGraphics.CGContextFillPath
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRef
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextRotateCTM
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextSetAlpha
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGContextSetLineWidth
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGContextSetRGBStrokeColor
import platform.CoreGraphics.CGContextStrokePath
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGPathCreateWithRoundedRect
import platform.CoreGraphics.CGPathRelease
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGInterpolationMedium
import platform.CoreText.CTLineCreateWithAttributedString
import platform.CoreText.CTLineGetImageBounds
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSAttributedString
import platform.Foundation.NSString
import platform.Foundation.create
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsPopContext
import platform.UIKit.UIGraphicsPushContext
import platform.UIKit.drawAtPoint
import platform.UIKit.sizeWithAttributes
import kotlin.math.PI

/**
 * [OverlayCanvas] на Core Graphics — тот же холст, что у Android поверх android.graphics.Canvas.
 *
 * Контекст уже перевёрнут вызывающим (ноль сверху слева, Y вниз — как на Android), поэтому
 * поворот на положительный угол здесь идёт по часовой стрелке, как у Canvas.rotate.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosOverlayCanvas(private val context: CGContextRef) : OverlayCanvas {

    private var depth = 0

    override fun save(): Int {
        CGContextSaveGState(context)
        return depth++
    }

    override fun restoreToCount(count: Int) {
        while (depth > count) {
            CGContextRestoreGState(context)
            depth--
        }
    }

    override fun rotate(degrees: Float, px: Float, py: Float) {
        CGContextTranslateCTM(context, px.toDouble(), py.toDouble())
        CGContextRotateCTM(context, degrees * PI / 180.0)
        CGContextTranslateCTM(context, -px.toDouble(), -py.toDouble())
    }

    override fun scale(sx: Float, sy: Float, px: Float, py: Float) {
        CGContextTranslateCTM(context, px.toDouble(), py.toDouble())
        CGContextScaleCTM(context, sx.toDouble(), sy.toDouble())
        CGContextTranslateCTM(context, -px.toDouble(), -py.toDouble())
    }

    override fun fillRect(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        setFill(color)
        CGContextFillRect(context, rect(left, top, right, bottom))
    }

    override fun fillRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int) {
        setFill(color)
        addRoundRect(left, top, right, bottom, radius)
        CGContextFillPath(context)
    }

    override fun strokeRoundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        strokeWidth: Float,
        color: Int,
    ) {
        CGContextSetRGBStrokeColor(context, red(color), green(color), blue(color), alpha(color))
        CGContextSetLineWidth(context, strokeWidth.toDouble())
        addRoundRect(left, top, right, bottom, radius)
        CGContextStrokePath(context)
    }

    override fun fillOval(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        setFill(color)
        CGContextFillEllipseInRect(context, rect(left, top, right, bottom))
    }

    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = textWidth(text, sizePx, bold)

    override fun inkVerticalBounds(text: String, sizePx: Float, bold: Boolean): InkBounds {
        // CoreText отдаёт чернильную рамку от базовой линии с осью Y вверх; у Android верх отрицательный
        val attributed = NSAttributedString.create(string = text, attributes = attributes(sizePx, bold, WHITE))
        val cf = CFBridgingRetain(attributed)?.reinterpret<cnames.structs.__CFAttributedString>() as CFAttributedStringRef?
            ?: return InkBounds(0f, 0f)
        val line = CTLineCreateWithAttributedString(cf)
        // без контекста: с ним рамка сдвинута на место прошлой надписи, а оно переживает кадры — и со второго кадра число
        // уезжало за край рамки
        val bounds: CValue<CGRect> = CTLineGetImageBounds(line, null)
        CFRelease(line)
        CFRelease(cf)
        return bounds.useContents { InkBounds(top = -(origin.y + size.height).toFloat(), bottom = -origin.y.toFloat()) }
    }

    override fun drawTextCentered(text: String, centerX: Float, y: Float, sizePx: Float, bold: Boolean, color: Int) {
        val attrs = attributes(sizePx, bold, color)
        val string = NSString.create(string = text)
        val width = string.sizeWithAttributes(attrs).useContents { width }
        // UIKit рисует строку от верха её рамки, а нам дана базовая линия: поднимаемся на ascender
        val top = y - font(sizePx, bold).ascender
        UIGraphicsPushContext(context)
        string.drawAtPoint(CGPointMake(centerX - width / 2.0, top), withAttributes = attrs)
        UIGraphicsPopContext()
    }

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float): Unit =
        drawPicture(picture, left, top, right, bottom, alpha = 1f)

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float, alpha: Float) {
        val image = (picture as ImagePicture).image ?: return
        CGContextSaveGState(context)
        CGContextSetInterpolationQuality(context, kCGInterpolationMedium)
        CGContextSetAlpha(context, alpha.toDouble())
        // у CGContextDrawImage ось Y смотрит вверх, а холст перевёрнут — без этого картинка легла бы вверх ногами
        CGContextTranslateCTM(context, left.toDouble(), bottom.toDouble())
        CGContextScaleCTM(context, 1.0, -1.0)
        CGContextDrawImage(context, CGRectMake(0.0, 0.0, (right - left).toDouble(), (bottom - top).toDouble()), image)
        CGContextRestoreGState(context)
    }

    private fun addRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        // радиус не больше половины стороны — иначе CGPath бросает исключение
        val r = minOf(radius, (right - left) / 2f, (bottom - top) / 2f).coerceAtLeast(0f).toDouble()
        val path = CGPathCreateWithRoundedRect(rect(left, top, right, bottom), r, r, null)
        CGContextAddPath(context, path)
        CGPathRelease(path)
    }

    private fun setFill(color: Int) {
        CGContextSetRGBFillColor(context, red(color), green(color), blue(color), alpha(color))
    }

    private fun rect(left: Float, top: Float, right: Float, bottom: Float) =
        CGRectMake(left.toDouble(), top.toDouble(), (right - left).toDouble(), (bottom - top).toDouble())
}

/** Холст для этого не нужен: ширину спрашивают ещё до того, как известен его размер. */
@OptIn(ExperimentalForeignApi::class)
internal fun textWidth(text: String, sizePx: Float, bold: Boolean): Float =
    NSString.create(string = text).sizeWithAttributes(attributes(sizePx, bold, WHITE)).useContents { width.toFloat() }

private fun attributes(sizePx: Float, bold: Boolean, color: Int): Map<Any?, Any?> = mapOf(
    NSFontAttributeName to font(sizePx, bold),
    NSForegroundColorAttributeName to UIColor(red = red(color), green = green(color), blue = blue(color), alpha = alpha(color)),
)

private fun font(sizePx: Float, bold: Boolean): UIFont =
    if (bold) UIFont.boldSystemFontOfSize(sizePx.toDouble()) else UIFont.systemFontOfSize(sizePx.toDouble())

private fun alpha(color: Int) = (color ushr 24 and 0xFF) / 255.0
private fun red(color: Int) = (color shr 16 and 0xFF) / 255.0
private fun green(color: Int) = (color shr 8 and 0xFF) / 255.0
private fun blue(color: Int) = (color and 0xFF) / 255.0
