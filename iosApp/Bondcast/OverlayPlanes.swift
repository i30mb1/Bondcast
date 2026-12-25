/// Слой оверлеев в цветах кадра: яркость на каждый пиксель, цвет на каждый квадрат 2×2. Альфа уже внутри.
///
/// Всё в целых числах и без объектов в циклах: во время мема слой бывает на весь кадр и меняется двадцать раз в секунду, а
/// впечатывается в каждый кадр камеры. Память переживает картинки.
final class OverlayPlanes {
    struct Colors: Equatable {
        let isFullRange: Bool
        let isBt601: Bool
    }

    private(set) var width = 0
    private(set) var height = 0
    private var luma: [UInt8] = [], lumaKeep: [UInt8] = []
    private var chroma: [UInt8] = [], chromaKeep: [UInt8] = []
    /// Где в каждой паре строк есть хоть что-то: прозрачное пропускаем.
    private var spans: [Range<Int>] = []

    /// `pixels` — BGRA с предумноженной альфой, стороны чётные.
    func fill(from pixels: UnsafePointer<UInt8>, rowBytes: Int, width: Int, height: Int, colors: Colors) {
        precondition(width % 2 == 0 && height % 2 == 0)
        self.width = width
        self.height = height
        let size = width * height
        if luma.count < size {
            luma = [UInt8](repeating: 0, count: size)
            lumaKeep = luma
            chroma = [UInt8](repeating: 0, count: size / 2)
            chromaKeep = chroma
        }
        if spans.count != height / 2 { spans = [Range<Int>](repeating: 0..<0, count: height / 2) }
        let k = Weights(colors)
        luma.withUnsafeMutableBufferPointer { luma in
            lumaKeep.withUnsafeMutableBufferPointer { lumaKeep in
                chroma.withUnsafeMutableBufferPointer { chroma in
                    chromaKeep.withUnsafeMutableBufferPointer { chromaKeep in
                        for pair in 0..<height / 2 {
                            let top = pixels + pair * 2 * rowBytes
                            let span = Self.span(top, top + rowBytes, width)
                            spans[pair] = span
                            if span.isEmpty { continue }
                            for row in 0...1 {
                                let at = (pair * 2 + row) * width
                                Self.light(top + row * rowBytes, luma.baseAddress! + at, lumaKeep.baseAddress! + at, span, k)
                            }
                            let at = pair * width
                            Self.color(top, top + rowBytes, chroma.baseAddress! + at, chromaKeep.baseAddress! + at, span, k)
                        }
                    }
                }
            }
        }
    }

    /// Впечатать в плоскости кадра: `lumaBase` и `chromaBase` — точки, куда ложится левый верхний угол слоя.
    func blend(lumaBase: UnsafeMutablePointer<UInt8>, lumaStride: Int, chromaBase: UnsafeMutablePointer<UInt8>, chromaStride: Int) {
        luma.withUnsafeBufferPointer { luma in
            lumaKeep.withUnsafeBufferPointer { lumaKeep in
                chroma.withUnsafeBufferPointer { chroma in
                    chromaKeep.withUnsafeBufferPointer { chromaKeep in
                        for (pair, span) in spans.enumerated() where !span.isEmpty {
                            for row in pair * 2...pair * 2 + 1 {
                                let at = row * width
                                Self.mix(luma.baseAddress! + at, lumaKeep.baseAddress! + at, lumaBase + row * lumaStride, span)
                            }
                            // строка цвета той же ширины в байтах: пар вдвое меньше, но в каждой два байта
                            let at = pair * width
                            Self.mix(chroma.baseAddress! + at, chromaKeep.baseAddress! + at, chromaBase + pair * chromaStride, span)
                        }
                    }
                }
            }
        }
    }

    /// То же задом наперёд, для кадра, который на экране перевернут: `lumaEnd` и `chromaEnd` — точки сразу за местом, где левый верхний
    /// угол слоя окажется правым.
    func blendFlipped(lumaEnd: UnsafeMutablePointer<UInt8>, lumaStride: Int, chromaEnd: UnsafeMutablePointer<UInt8>, chromaStride: Int) {
        luma.withUnsafeBufferPointer { luma in
            lumaKeep.withUnsafeBufferPointer { lumaKeep in
                chroma.withUnsafeBufferPointer { chroma in
                    chromaKeep.withUnsafeBufferPointer { chromaKeep in
                        for (pair, span) in spans.enumerated() where !span.isEmpty {
                            for row in pair * 2...pair * 2 + 1 {
                                let (add, keep) = (luma.baseAddress! + row * width, lumaKeep.baseAddress! + row * width)
                                let end = lumaEnd + row * lumaStride
                                for x in span { Self.mix(add[x], keep[x], &end[-1 - x]) }
                            }
                            let (add, keep) = (chroma.baseAddress! + pair * width, chromaKeep.baseAddress! + pair * width)
                            let end = chromaEnd + pair * chromaStride
                            // два цвета одной точки местами не меняются
                            for x in stride(from: span.lowerBound, to: span.upperBound, by: 2) {
                                Self.mix(add[x], keep[x], &end[-2 - x])
                                Self.mix(add[x + 1], keep[x + 1], &end[-1 - x])
                            }
                        }
                    }
                }
            }
        }
    }

    /// Доли цветов в 1/65536. Последняя — при альфе: сдвиг чёрного и серого, тоже предумноженный.
    private struct Weights {
        let y: (b: Int32, g: Int32, r: Int32, a: Int32)
        let u: (b: Int32, g: Int32, r: Int32)
        let v: (b: Int32, g: Int32, r: Int32)

        init(_ colors: Colors) {
            let (kr, kb): (Double, Double) = colors.isBt601 ? (0.299, 0.114) : (0.2126, 0.0722)
            let kg = 1 - kr - kb
            let (black, light, color): (Double, Double, Double) = colors.isFullRange ? (0, 1, 1) : (16, 219.0 / 255, 224.0 / 255)
            func fixed(_ value: Double) -> Int32 { Int32((value * 65536).rounded()) }
            y = (fixed(kb * light), fixed(kg * light), fixed(kr * light), fixed(black / 255))
            let (cb, cr) = (color / (2 * (1 - kb)), color / (2 * (1 - kr)))
            u = (fixed((1 - kb) * cb), fixed(-kg * cb), fixed(-kr * cb))
            v = (fixed(-kb * cr), fixed(-kg * cr), fixed((1 - kr) * cr))
        }
    }

    /// Чётный промежуток, за которым в обеих строках прозрачно.
    private static func span(_ one: UnsafePointer<UInt8>, _ two: UnsafePointer<UInt8>, _ width: Int) -> Range<Int> {
        var first = 0
        while first < width, one[first * 4 + 3] | two[first * 4 + 3] == 0 { first += 1 }
        if first == width { return 0..<0 }
        var last = width - 1
        while one[last * 4 + 3] | two[last * 4 + 3] == 0 { last -= 1 }
        return first & ~1..<(last + 2) & ~1
    }

    private static func light(
        _ from: UnsafePointer<UInt8>, _ add: UnsafeMutablePointer<UInt8>, _ keep: UnsafeMutablePointer<UInt8>, _ span: Range<Int>, _ k: Weights
    ) {
        let y = k.y
        for x in span {
            let p = from + x * 4
            let alpha = p[3]
            let sum = Int32(p[0]) &* y.b &+ Int32(p[1]) &* y.g &+ Int32(p[2]) &* y.r &+ Int32(alpha) &* y.a &+ 32768
            add[x] = UInt8(truncatingIfNeeded: min(255, sum >> 16))
            keep[x] = 255 &- alpha
        }
    }

    private static func color(
        _ one: UnsafePointer<UInt8>, _ two: UnsafePointer<UInt8>,
        _ add: UnsafeMutablePointer<UInt8>, _ keep: UnsafeMutablePointer<UInt8>, _ span: Range<Int>, _ k: Weights
    ) {
        let (u, v) = (k.u, k.v)
        // 128 при полной альфе, сложенной по четырём пикселям
        let grey = Int32((128.0 / 255 * 65536).rounded())
        for i in span.lowerBound / 2..<span.upperBound / 2 {
            let (p, q) = (one + i * 8, two + i * 8)
            let b = Int32(p[0]) &+ Int32(p[4]) &+ Int32(q[0]) &+ Int32(q[4])
            let g = Int32(p[1]) &+ Int32(p[5]) &+ Int32(q[1]) &+ Int32(q[5])
            let r = Int32(p[2]) &+ Int32(p[6]) &+ Int32(q[2]) &+ Int32(q[6])
            let a = Int32(p[3]) &+ Int32(p[7]) &+ Int32(q[3]) &+ Int32(q[7])
            let base = a &* grey &+ 131_072
            let cb = (b &* u.b &+ g &* u.g &+ r &* u.r &+ base) >> 18
            let cr = (b &* v.b &+ g &* v.g &+ r &* v.r &+ base) >> 18
            add[i * 2] = UInt8(truncatingIfNeeded: max(0, min(255, cb)))
            add[i * 2 + 1] = UInt8(truncatingIfNeeded: max(0, min(255, cr)))
            let rest = UInt8(truncatingIfNeeded: 255 &- (a &+ 2) >> 2)
            keep[i * 2] = rest
            keep[i * 2 + 1] = rest
        }
    }

    private static func mix(
        _ add: UnsafePointer<UInt8>, _ keep: UnsafePointer<UInt8>, _ line: UnsafeMutablePointer<UInt8>, _ span: Range<Int>
    ) {
        for x in span { mix(add[x], keep[x], &line[x]) }
    }

    @inline(__always)
    private static func mix(_ add: UInt8, _ keep: UInt8, _ point: inout UInt8) {
        // деление на 255 с округлением
        let product = UInt16(point) &* UInt16(keep) &+ 128
        let rest = (product &+ product >> 8) >> 8
        point = UInt8(truncatingIfNeeded: min(255, UInt16(add) &+ rest))
    }
}
