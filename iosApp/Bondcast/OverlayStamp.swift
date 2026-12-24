import CoreGraphics
import CoreVideo
import Foundation

/// Впечатывает оверлеи прямо в кадр камеры.
///
/// Режим offscreen у HaishinKit ради бейджа в полтора процента кадра собирает весь кадр заново, да ещё в такт экрану,
/// а не камере: на iPhone 16 Pro выходило 10 к/с вместо 24. Здесь частоту задаёт камера, а работы — на площадь бейджа.
/// GPU не нужен, поэтому оверлеи остаются в эфире и в свёрнутом приложении.
final class OverlayStamp: @unchecked Sendable {
    private let lock = NSLock()
    private var picture: Picture?
    private var ready: Ready?

    /// Картинка, её левый верхний угол и размер кадра, в пикселях которого она нарисована; nil — убрать.
    func show(_ image: CGImage?, at origin: CGPoint, frame: CGSize) {
        lock.withLock {
            picture = image.map { Picture(image: $0, origin: origin, frame: frame) }
            ready = nil
        }
    }

    var hasPicture: Bool { lock.withLock { picture != nil } }

    /// @return false — такой формат кадра не умеем, оверлея в нём нет
    @discardableResult
    func apply(to buffer: CVPixelBuffer) -> Bool {
        lock.withLock {
            guard let picture else { return true }
            guard let look = Look(buffer) else { return false }
            if ready?.look != look { ready = Ready(picture, look) }
            guard let ready, CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { return false }
            defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
            ready.blend(into: buffer)
            return true
        }
    }

    private struct Picture {
        let image: CGImage
        let origin: CGPoint
        let frame: CGSize
    }

    /// Всё, от чего зависит подготовленная картинка.
    private struct Look: Equatable {
        let width: Int
        let height: Int
        let isFullRange: Bool
        let isBt601: Bool

        init?(_ buffer: CVPixelBuffer) {
            switch CVPixelBufferGetPixelFormatType(buffer) {
            case kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange: isFullRange = false
            case kCVPixelFormatType_420YpCbCr8BiPlanarFullRange: isFullRange = true
            default: return nil
            }
            width = CVPixelBufferGetWidth(buffer)
            height = CVPixelBufferGetHeight(buffer)
            let matrix = CVBufferCopyAttachment(buffer, kCVImageBufferYCbCrMatrixKey, nil) as? String
            isBt601 = matrix == kCVImageBufferYCbCrMatrix_ITU_R_601_4 as String
        }
    }

    /// Картинка в цветах кадра: яркость на каждый пиксель, цвет на каждый квадрат 2×2. Альфа уже внутри.
    private struct Ready {
        let look: Look
        private var left = 0, top = 0, width = 0, height = 0
        private var luma: [UInt8] = [], lumaKeep: [UInt8] = []
        private var chroma: [UInt8] = [], chromaKeep: [UInt8] = []

        init?(_ picture: Picture, _ look: Look) {
            self.look = look
            let (sx, sy) = (CGFloat(look.width) / picture.frame.width, CGFloat(look.height) / picture.frame.height)
            let place = CGRect(
                x: picture.origin.x * sx, y: picture.origin.y * sy,
                width: CGFloat(picture.image.width) * sx, height: CGFloat(picture.image.height) * sy
            )
            // цвет один на два пикселя — границы чётные
            left = max(0, Int(place.minX) & ~1)
            top = max(0, Int(place.minY) & ~1)
            width = min(look.width & ~1, (Int(place.maxX.rounded(.up)) + 1) & ~1) - left
            height = min(look.height & ~1, (Int(place.maxY.rounded(.up)) + 1) & ~1) - top
            guard width > 0, height > 0 else { return nil }

            let row = width * 4
            var pixels = [UInt8](repeating: 0, count: row * height)
            let isDrawn = pixels.withUnsafeMutableBytes { raw in
                guard let context = CGContext(
                    data: raw.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: row,
                    space: CGColorSpaceCreateDeviceRGB(),
                    bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
                ) else { return false }
                // у Core Graphics ноль снизу
                context.draw(picture.image, in: CGRect(
                    x: place.minX - CGFloat(left), y: CGFloat(height) - (place.maxY - CGFloat(top)),
                    width: place.width, height: place.height
                ))
                return true
            }
            guard isDrawn else { return nil }
            convert(pixels, row)
        }

        private mutating func convert(_ pixels: [UInt8], _ row: Int) {
            let (kr, kb): (Float, Float) = look.isBt601 ? (0.299, 0.114) : (0.2126, 0.0722)
            let kg = 1 - kr - kb
            let (black, lumaScale, chromaScale): (Float, Float, Float) = look.isFullRange ? (0, 1, 1) : (16, 219 / 255, 224 / 255)
            luma = [UInt8](repeating: 0, count: width * height)
            lumaKeep = luma
            chroma = [UInt8](repeating: 0, count: width * height / 2)
            chromaKeep = chroma
            func byte(_ value: Float) -> UInt8 { UInt8(max(0, min(255, value.rounded()))) }
            for y in stride(from: 0, to: height, by: 2) {
                for x in stride(from: 0, to: width, by: 2) {
                    var (blue, green, red, alpha): (Float, Float, Float, Float) = (0, 0, 0, 0)
                    for (dx, dy) in [(0, 0), (1, 0), (0, 1), (1, 1)] {
                        let p = (y + dy) * row + (x + dx) * 4
                        let (b, g, r, a) = (Float(pixels[p]), Float(pixels[p + 1]), Float(pixels[p + 2]), Float(pixels[p + 3]))
                        let i = (y + dy) * width + x + dx
                        luma[i] = byte(black * a / 255 + (kr * r + kg * g + kb * b) * lumaScale)
                        lumaKeep[i] = 255 - pixels[p + 3]
                        blue += b / 4; green += g / 4; red += r / 4; alpha += a / 4
                    }
                    let light = kr * red + kg * green + kb * blue
                    let i = y / 2 * width + x
                    chroma[i] = byte(128 * alpha / 255 + (blue - light) / (2 * (1 - kb)) * chromaScale)
                    chroma[i + 1] = byte(128 * alpha / 255 + (red - light) / (2 * (1 - kr)) * chromaScale)
                    chromaKeep[i] = byte(255 - alpha)
                    chromaKeep[i + 1] = chromaKeep[i]
                }
            }
        }

        func blend(into buffer: CVPixelBuffer) {
            blend(luma, lumaKeep, rows: height, top: top, into: buffer, plane: 0)
            blend(chroma, chromaKeep, rows: height / 2, top: top / 2, into: buffer, plane: 1)
        }

        /// Строка цвета той же ширины в байтах, что и строка яркости: пар вдвое меньше, но в каждой два байта.
        private func blend(_ add: [UInt8], _ keep: [UInt8], rows: Int, top: Int, into buffer: CVPixelBuffer, plane: Int) {
            guard let base = CVPixelBufferGetBaseAddressOfPlane(buffer, plane) else { return }
            let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, plane)
            add.withUnsafeBufferPointer { add in
                keep.withUnsafeBufferPointer { keep in
                    for y in 0..<rows {
                        let line = base.advanced(by: (top + y) * stride + left).assumingMemoryBound(to: UInt8.self)
                        for x in 0..<width {
                            let i = y * width + x
                            let rest = (Int32(line[x]) * Int32(keep[i]) + 127) / 255
                            line[x] = UInt8(truncatingIfNeeded: min(255, Int32(add[i]) + rest))
                        }
                    }
                }
            }
        }
    }
}
