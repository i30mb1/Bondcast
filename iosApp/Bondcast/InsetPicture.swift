import CoreMedia
import CoreVideo
import Foundation
import Shared

/// Последний кадр второй камеры, который впечатывается врезкой в кадр основной.
///
/// Камера сама отдаёт его нужного размера, поэтому работы — скопировать строки. Кадр копируем сразу и отпускаем: буферов у
/// камеры несколько штук, и задержанный остановил бы съёмку.
final class InsetPicture: @unchecked Sendable {
    /// Скругление и рамка — доли половины меньшей стороны, как у CameraX: врезка одинаковая на обоих телефонах.
    private static let cornerRatio: Float = 0.08
    private static let borderRatio: Float = 0.012
    /// Кадр старше — вторая камера молчит. Лучше без врезки, чем с застывшей.
    private static let maxAge = 0.5

    struct Place: Equatable {
        var offsetX: Float
        var offsetY: Float
        var scale: Float
    }

    private let lock = NSLock()
    private var isShown = false
    private var place = Place(offsetX: 0, offsetY: 0, scale: 0.28)
    private var frame: Frame?
    private var shape: Shape?
    private var spot: Spot?
    private var isRefusalLogged = false

    func setPlace(_ place: Place) {
        lock.withLock {
            self.place = place
            spot = nil
        }
    }

    func setShown(_ shown: Bool) {
        lock.withLock {
            isShown = shown
            if !shown { frame = nil }
        }
    }

    /// Камеры поменялись: старая картинка врезки к новой паре не относится.
    func clear() {
        lock.withLock { frame = nil }
    }

    func take(_ sampleBuffer: CMSampleBuffer) {
        guard let buffer = sampleBuffer.imageBuffer else { return }
        let time = sampleBuffer.presentationTimeStamp.seconds
        lock.withLock {
            guard isShown else { return }
            // память под кадр одна на всю съёмку, пока не сменился размер
            var next = frame ?? Frame()
            frame = nil
            if next.copy(buffer, time) { frame = next }
        }
    }

    func apply(to sampleBuffer: CMSampleBuffer) {
        guard let buffer = sampleBuffer.imageBuffer else { return }
        let now = sampleBuffer.presentationTimeStamp.seconds
        lock.withLock {
            guard isShown, let frame, abs(now - frame.time) < Self.maxAge else { return }
            guard frame.format == CVPixelBufferGetPixelFormatType(buffer) else { return refuse(buffer) }
            let (width, height) = (CVPixelBufferGetWidth(buffer), CVPixelBufferGetHeight(buffer))
            if spot?.frameWidth != width || spot?.frameHeight != height {
                let rect = InsetRules.shared.place(
                    offsetX: place.offsetX, offsetY: place.offsetY, scale: place.scale,
                    frameWidth: Int32(width), frameHeight: Int32(height)
                )
                spot = Spot(frameWidth: width, frameHeight: height, left: Int(rect.left), top: Int(rect.top))
            }
            guard let spot, spot.left + frame.width <= width, spot.top + frame.height <= height else { return }
            if shape?.fits(frame) != true {
                shape = Shape(frame, cornerRatio: Self.cornerRatio, borderRatio: Self.borderRatio)
            }
            guard let shape, CVPixelBufferLockBaseAddress(buffer, []) == kCVReturnSuccess else { return }
            defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
            shape.luma.draw(frame.luma, into: buffer, plane: 0, left: spot.left, top: spot.top)
            shape.chroma.draw(frame.chroma, into: buffer, plane: 1, left: spot.left, top: spot.top / 2)
        }
    }

    private func refuse(_ buffer: CVPixelBuffer) {
        guard !isRefusalLogged else { return }
        isRefusalLogged = true
        NSLog("[Inset] у камер разный формат кадра (%u), врезки нет", CVPixelBufferGetPixelFormatType(buffer))
    }

    private struct Spot {
        let frameWidth: Int
        let frameHeight: Int
        let left: Int
        let top: Int
    }

    /// Копия кадра без отступов в конце строк.
    private struct Frame {
        private(set) var width = 0
        private(set) var height = 0
        private(set) var format: OSType = 0
        private(set) var time = 0.0
        private(set) var luma: [UInt8] = []
        private(set) var chroma: [UInt8] = []

        mutating func copy(_ buffer: CVPixelBuffer, _ time: Double) -> Bool {
            let format = CVPixelBufferGetPixelFormatType(buffer)
            guard
                format == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange || format == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
                CVPixelBufferLockBaseAddress(buffer, .readOnly) == kCVReturnSuccess
            else { return false }
            defer { CVPixelBufferUnlockBaseAddress(buffer, .readOnly) }
            (width, height) = (CVPixelBufferGetWidth(buffer) & ~1, CVPixelBufferGetHeight(buffer) & ~1)
            self.format = format
            self.time = time
            return Self.copy(buffer, 0, width, height, &luma) && Self.copy(buffer, 1, width, height / 2, &chroma)
        }

        private static func copy(_ buffer: CVPixelBuffer, _ plane: Int, _ width: Int, _ rows: Int, _ bytes: inout [UInt8]) -> Bool {
            guard let base = CVPixelBufferGetBaseAddressOfPlane(buffer, plane) else { return false }
            let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, plane)
            if bytes.count != width * rows { bytes = [UInt8](repeating: 0, count: width * rows) }
            bytes.withUnsafeMutableBytes { target in
                guard let start = target.baseAddress else { return }
                for row in 0..<rows { memcpy(start + row * width, base + row * stride, width) }
            }
            return true
        }
    }

    /// Скруглённый прямоугольник с белой рамкой. Считается один раз на размер: внутри строки копируются целиком, а
    /// смешиваются только точки на рамке и углах.
    private struct Shape {
        let luma: Plane
        let chroma: Plane
        private let width: Int
        private let height: Int
        private let format: OSType

        init(_ frame: Frame, cornerRatio: Float, borderRatio: Float) {
            (width, height, format) = (frame.width, frame.height, frame.format)
            let half = Float(min(width, height)) / 2
            let (radius, border) = (half * cornerRatio, half * borderRatio)
            let (halfWidth, halfHeight) = (Float(width) / 2, Float(height) / 2)
            // расстояние до края врезки: внутри меньше нуля
            func distance(_ x: Float, _ y: Float) -> Float {
                let (dx, dy) = (abs(x - halfWidth) - halfWidth + radius, abs(y - halfHeight) - halfHeight + radius)
                return min(max(dx, dy), 0) + hypotf(max(dx, 0), max(dy, 0)) - radius
            }
            let white: Float = frame.format == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange ? 255 : 235
            luma = Plane(width: width, rows: height, samples: 1, border: border, white: white) { distance(Float($0) + 0.5, Float($1) + 0.5) }
            chroma = Plane(width: width, rows: height / 2, samples: 2, border: border, white: 128) {
                distance(Float($0 / 2 * 2) + 1, Float($1 * 2) + 1)
            }
        }

        func fits(_ frame: Frame) -> Bool { width == frame.width && height == frame.height && format == frame.format }
    }

    private struct Plane {
        /// Точка на границе: сколько в ней врезки, белой рамки и кадра под ней. В сумме 256.
        private struct Edge {
            let index: Int
            let inset: Int32
            let white: Int32
            let under: Int32
        }

        private let width: Int
        /// Для каждой строки — сплошная середина; остальное в [edges].
        private var solid: [Range<Int>] = []
        private var edges: [Edge] = []
        private var edgeStarts: [Int] = []

        /// @param samples байтов на точку цвета в строке: у яркости один, у цвета пара, и каждая покрывает 2×2
        init(width: Int, rows: Int, samples: Int, border: Float, white: Float, distance: (Int, Int) -> Float) {
            self.width = width
            func cover(_ distance: Float) -> Float { max(0, min(1, 0.5 - distance / Float(samples))) }
            for row in 0..<rows {
                edgeStarts.append(edges.count)
                var range: Range<Int>?
                for x in 0..<width {
                    let d = distance(x, row)
                    let inner = Int32((cover(d + border) * 256).rounded())
                    let outer = max(inner, Int32((cover(d) * 256).rounded()))
                    if inner == 256 {
                        range = (range?.lowerBound ?? x)..<(x + 1)
                    } else {
                        edges.append(Edge(index: x, inset: inner, white: (outer - inner) * Int32(white), under: 256 - outer))
                    }
                }
                solid.append(range ?? 0..<0)
            }
            edgeStarts.append(edges.count)
        }

        func draw(_ picture: [UInt8], into buffer: CVPixelBuffer, plane: Int, left: Int, top: Int) {
            guard let base = CVPixelBufferGetBaseAddressOfPlane(buffer, plane) else { return }
            let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, plane)
            picture.withUnsafeBufferPointer { picture in
                guard let start = picture.baseAddress else { return }
                for row in solid.indices {
                    let line = (base + (top + row) * stride + left).assumingMemoryBound(to: UInt8.self)
                    let source = start + row * width
                    let range = solid[row]
                    if !range.isEmpty { memcpy(line + range.lowerBound, source + range.lowerBound, range.count) }
                    for edge in edges[edgeStarts[row]..<edgeStarts[row + 1]] {
                        let mixed = Int32(source[edge.index]) * edge.inset + edge.white + Int32(line[edge.index]) * edge.under
                        line[edge.index] = UInt8(truncatingIfNeeded: (mixed + 128) >> 8)
                    }
                }
            }
        }
    }
}
