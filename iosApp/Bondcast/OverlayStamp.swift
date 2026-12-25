import CoreGraphics
import CoreVideo
import Foundation

/// Впечатывает оверлеи прямо в кадр камеры.
///
/// Режим offscreen у HaishinKit ради бейджа в полтора процента кадра собирает весь кадр заново, да ещё в такт экрану,
/// а не камере: на iPhone 16 Pro выходило 10 к/с вместо 24. Здесь частоту задаёт камера, а работы — на площадь оверлеев.
/// GPU не нужен, поэтому оверлеи остаются в эфире и в свёрнутом приложении.
///
/// Новую картинку готовит тот, кто её принёс: у мема их двадцать в секунду, и поток камеры ждал бы каждую.
final class OverlayStamp: @unchecked Sendable {

    /// Слой в пикселях кадра `frameWidth`×`frameHeight`: BGRA с предумноженной альфой. Память живёт только до конца вызова.
    struct Picture {
        let pixels: UnsafeRawPointer
        let rowBytes: Int
        let width: Int
        let height: Int
        let left: Int
        let top: Int
        let frameWidth: Int
        let frameHeight: Int
    }

    private let lock = NSLock()
    /// Под замком: слой, который впечатывают, и вид последнего кадра камеры.
    private var front = Layer()
    private var isShown = false
    private var lastLook: Look?
    /// Трогает только `show`.
    private var back = Layer()

    /// Показать картинку вместо прежней; nil — убрать. Зовут по одному за раз.
    func show(_ picture: Picture?) {
        guard let picture else {
            lock.withLock { isShown = false }
            return
        }
        back.load(picture)
        // кадров ещё не было — подготовим под первый же
        if let look = lock.withLock({ lastLook }) { back.prepare(for: look) }
        lock.withLock {
            swap(&front, &back)
            isShown = true
        }
    }

    var hasPicture: Bool { lock.withLock { isShown } }

    /// @param isFlipped впечатать задом наперёд: этот кадр перевернёт экран, и надпись снова станет читаемой и на своём месте
    /// @return false — такой формат кадра не умеем, оверлея в нём нет
    @discardableResult
    func apply(to buffer: CVPixelBuffer, isFlipped: Bool = false) -> Bool {
        lock.withLock {
            let look = Look(buffer)
            lastLook = look
            guard isShown else { return true }
            guard let look else { return false }
            // камера сменила размер или цвета
            if front.look != look { front.prepare(for: look) }
            guard CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { return false }
            defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
            front.blend(into: buffer, isFlipped: isFlipped)
            return true
        }
    }

    /// Всё, от чего зависит подготовленная картинка.
    private struct Look: Equatable {
        let width: Int
        let height: Int
        let colors: OverlayPlanes.Colors

        init?(_ buffer: CVPixelBuffer) {
            let isFullRange: Bool
            switch CVPixelBufferGetPixelFormatType(buffer) {
            case kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange: isFullRange = false
            case kCVPixelFormatType_420YpCbCr8BiPlanarFullRange: isFullRange = true
            default: return nil
            }
            width = CVPixelBufferGetWidth(buffer)
            height = CVPixelBufferGetHeight(buffer)
            let matrix = CVBufferCopyAttachment(buffer, kCVImageBufferYCbCrMatrixKey, nil) as? String
            colors = .init(isFullRange: isFullRange, isBt601: matrix == kCVImageBufferYCbCrMatrix_ITU_R_601_4 as String)
        }
    }

    /// Своя копия картинки и она же в цветах кадра.
    private final class Layer {
        private(set) var look: Look?
        private let planes = OverlayPlanes()
        private var isEmpty = true
        private var left = 0, top = 0
        private var copy: [UInt8] = []
        private var width = 0, height = 0
        /// Где картинка лежит в кадре, доли кадра на случай другого размера.
        private var place = CGRect.zero
        private var frame = CGSize(width: 1, height: 1)

        func load(_ picture: Picture) {
            look = nil
            (width, height) = (picture.width, picture.height)
            place = CGRect(x: picture.left, y: picture.top, width: width, height: height)
            frame = CGSize(width: max(1, picture.frameWidth), height: max(1, picture.frameHeight))
            let row = width * 4
            if copy.count != row * height { copy = [UInt8](repeating: 0, count: row * height) }
            copy.withUnsafeMutableBytes { to in
                guard let to = to.baseAddress else { return }
                for y in 0..<height { memcpy(to + y * row, picture.pixels + y * picture.rowBytes, row) }
            }
        }

        func prepare(for look: Look) {
            self.look = look
            isEmpty = true
            let isSameSize = frame.width == CGFloat(look.width) && frame.height == CGFloat(look.height)
            let (x, y) = (Int(place.minX), Int(place.minY))
            // цвет один на два пикселя — границы чётные. Обычно так и есть: холст рисуют в пикселях эфира
            let isAligned = [x, y, width, height].allSatisfy { $0 % 2 == 0 } && x + width <= look.width && y + height <= look.height
            if isSameSize && isAligned {
                guard width > 0, height > 0 else { return }
                (left, top) = (x, y)
                fill(from: copy, width: width, height: height, look: look)
            } else {
                stretch(for: look)
            }
        }

        private func fill(from pixels: [UInt8], width: Int, height: Int, look: Look) {
            pixels.withUnsafeBufferPointer {
                guard let base = $0.baseAddress else { return }
                planes.fill(from: base, rowBytes: width * 4, width: width, height: height, colors: look.colors)
                isEmpty = false
            }
        }

        /// Кадр камеры другого размера, чем тот, под который рисовали.
        private func stretch(for look: Look) {
            let (sx, sy) = (CGFloat(look.width) / frame.width, CGFloat(look.height) / frame.height)
            let target = CGRect(x: place.minX * sx, y: place.minY * sy, width: place.width * sx, height: place.height * sy)
            left = max(0, Int(target.minX) & ~1)
            top = max(0, Int(target.minY) & ~1)
            let wide = min(look.width & ~1, (Int(target.maxX.rounded(.up)) + 1) & ~1) - left
            let high = min(look.height & ~1, (Int(target.maxY.rounded(.up)) + 1) & ~1) - top
            guard wide > 0, high > 0 else { return }
            let info = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
            let space = CGColorSpaceCreateDeviceRGB()
            var stretched = [UInt8](repeating: 0, count: wide * 4 * high)
            let isDrawn = copy.withUnsafeMutableBytes { from in
                stretched.withUnsafeMutableBytes { to in
                    guard
                        let image = CGContext(
                            data: from.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                            space: space, bitmapInfo: info
                        )?.makeImage(),
                        let context = CGContext(
                            data: to.baseAddress, width: wide, height: high, bitsPerComponent: 8, bytesPerRow: wide * 4,
                            space: space, bitmapInfo: info
                        )
                    else { return false }
                    // у Core Graphics ноль снизу
                    context.draw(image, in: CGRect(
                        x: target.minX - CGFloat(left), y: CGFloat(high) - (target.maxY - CGFloat(top)),
                        width: target.width, height: target.height
                    ))
                    return true
                }
            }
            if isDrawn { fill(from: stretched, width: wide, height: high, look: look) }
        }

        func blend(into buffer: CVPixelBuffer, isFlipped: Bool) {
            guard
                !isEmpty,
                let luma = CVPixelBufferGetBaseAddressOfPlane(buffer, 0),
                let chroma = CVPixelBufferGetBaseAddressOfPlane(buffer, 1)
            else { return }
            let lumaStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
            let chromaStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 1)
            if isFlipped {
                let right = CVPixelBufferGetWidth(buffer) - left
                return planes.blendFlipped(
                    lumaEnd: luma.advanced(by: top * lumaStride + right).assumingMemoryBound(to: UInt8.self), lumaStride: lumaStride,
                    chromaEnd: chroma.advanced(by: top / 2 * chromaStride + right).assumingMemoryBound(to: UInt8.self), chromaStride: chromaStride
                )
            }
            planes.blend(
                lumaBase: luma.advanced(by: top * lumaStride + left).assumingMemoryBound(to: UInt8.self), lumaStride: lumaStride,
                chromaBase: chroma.advanced(by: top / 2 * chromaStride + left).assumingMemoryBound(to: UInt8.self), chromaStride: chromaStride
            )
        }
    }
}
