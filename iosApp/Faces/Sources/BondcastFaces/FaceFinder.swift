import CoreVideo
import Foundation
import MediaPipeTasksVision
import VideoToolbox

/// Точки лиц в кадре камеры — та же модель и те же точки, что у MediaPipeFaceFinder на Android.
///
/// Работа в два шага. `snap` снимает уменьшенную копию кадра — в потоке камеры и до рисования эффекта, иначе модель увидит лицо уже
/// под маской. `find` разбирает её в своём потоке; пока он не закончил, новую копию не снимаем.
///
/// Считает на процессоре: GPU в свёрнутом приложении система не даёт.
public final class FaceFinder: @unchecked Sendable {

    public enum Failure: Error {
        case noBuffer(CVReturn)
        case noCopy(OSStatus)
        /// Сетка не из 478 точек: модель не та.
        case wrongMesh(Int)
    }

    /// Чисел на лицо: x, y и глубина каждой из 478 точек сетки MediaPipe.
    public static let numbersPerFace = 478 * 3

    private enum Turn { case free, copying, copied, finding }

    private let model: String
    private let maxFaces: Int
    private let longSide: Int
    private let lock = NSLock()
    private var turn = Turn.free

    // дальше — по очереди: сначала снимок, потом разбор, вместе они не бывают
    private var transfer: VTPixelTransferSession?
    private var copy: CVPixelBuffer?
    private var frameWidth: Float = 0
    private var frameHeight: Float = 0
    private var timeMs = 0
    private var lastMs = 0
    private var landmarker: FaceLandmarker?

    /// Модель открывается при первом разборе, а не здесь: это дольше кадра.
    ///
    /// - Parameters:
    ///   - model: путь к faces.task.
    ///   - maxFaces: больше одного, даже если нужно одно: на единственном лице MediaPipe сглаживает точки сама, а сглаживаем мы.
    ///   - longSide: длинная сторона копии, как FaceFeed.LONG_SIDE на Android. Мельче — дальние лица пропадут.
    public init(model: String, maxFaces: Int = 4, longSide: Int = 960) {
        self.model = model
        self.maxFaces = maxFaces
        self.longSide = longSide
    }

    deinit {
        if let transfer { VTPixelTransferSessionInvalidate(transfer) }
    }

    /// Снять копию. Кадр не меняем и не держим: буферов у камеры несколько штук. Неразобранную копию заменит свежая.
    ///
    /// - Parameter frame: кадр камеры в любом формате, лица стоят прямо.
    /// - Returns: false — модель ещё занята прошлой, этот кадр пропускаем.
    public func snap(_ frame: CVPixelBuffer, timeMs: Int) throws -> Bool {
        guard take(from: [.free, .copied], to: .copying) else { return false }
        do {
            let copy = try copy(for: frame)
            let status = VTPixelTransferSessionTransferImage(try session(), from: frame, to: copy)
            guard status == noErr else { throw Failure.noCopy(status) }
        } catch {
            set(.free)
            throw error
        }
        frameWidth = Float(CVPixelBufferGetWidth(frame))
        frameHeight = Float(CVPixelBufferGetHeight(frame))
        self.timeMs = timeMs
        set(.copied)
        return true
    }

    /// Разобрать последнюю копию. Зовите не из потока камеры.
    ///
    /// - Parameter points: место под `numbersPerFace` чисел на лицо. По точке — x, y и глубина в пикселях кадра, ось y вниз;
    ///   глубина у MediaPipe в долях ширины, ближе к камере — меньше. Лица, которым не хватило места, пропадут.
    /// - Returns: сколько лиц записано; nil — разбирать нечего, снимка не было.
    public func find(into points: UnsafeMutableBufferPointer<Float>) throws -> Int? {
        guard take(from: [.copied], to: .finding) else { return nil }
        defer { set(.free) }
        guard let copy else { return nil }
        // время обязано расти, иначе MediaPipe бросает
        lastMs = max(lastMs + 1, timeMs)
        let faces = try opened().detect(videoFrame: MPImage(pixelBuffer: copy), timestampInMilliseconds: lastMs).faceLandmarks
        let count = min(faces.count, points.count / Self.numbersPerFace)
        for (number, face) in faces.prefix(count).enumerated() {
            guard face.count * 3 == Self.numbersPerFace else { throw Failure.wrongMesh(face.count) }
            var at = number * Self.numbersPerFace
            for point in face {
                points[at] = point.x * frameWidth
                points[at + 1] = point.y * frameHeight
                points[at + 2] = point.z * frameWidth
                at += 3
            }
        }
        return count
    }

    private func take(from allowed: [Turn], to next: Turn) -> Bool {
        lock.withLock {
            guard allowed.contains(turn) else { return false }
            turn = next
            return true
        }
    }

    private func set(_ next: Turn) { lock.withLock { turn = next } }

    private func opened() throws -> FaceLandmarker {
        if let landmarker { return landmarker }
        var options = FaceLandmarkerOptions()
        options.baseOptions.modelAssetPath = model
        options.baseOptions.delegate = .cpu
        options.runningMode = .video
        options.numFaces = maxFaces
        let made = try FaceLandmarker(options: options)
        landmarker = made
        return made
    }

    private func session() throws -> VTPixelTransferSession {
        if let transfer { return transfer }
        let status = VTPixelTransferSessionCreate(allocator: nil, pixelTransferSessionOut: &transfer)
        guard let transfer else { throw Failure.noCopy(status) }
        return transfer
    }

    /// Место под копию в BGRA: другого вида MediaPipe не берёт. Одно на все кадры, пока не сменился размер.
    private func copy(for frame: CVPixelBuffer) throws -> CVPixelBuffer {
        let (width, height) = (CVPixelBufferGetWidth(frame), CVPixelBufferGetHeight(frame))
        let scale = min(1, Double(longSide) / Double(max(width, height)))
        let (wide, high) = (Int(Double(width) * scale) & ~1, Int(Double(height) * scale) & ~1)
        if let copy, CVPixelBufferGetWidth(copy) == wide, CVPixelBufferGetHeight(copy) == high { return copy }
        copy = nil
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey: [:] as CFDictionary] as CFDictionary
        let status = CVPixelBufferCreate(nil, wide, high, kCVPixelFormatType_32BGRA, attributes, &copy)
        guard let copy else { throw Failure.noBuffer(status) }
        return copy
    }
}
