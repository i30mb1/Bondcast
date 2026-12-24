import CoreMedia
import CoreVideo
import Foundation
import MediaPipeTasksVision
import VideoToolbox

/// Точки лиц в кадре камеры — та же модель и те же точки, что у MediaPipeFaceFinder на Android.
///
/// Считает на процессоре: GPU в свёрнутом приложении система не даёт. Не потокобезопасен — зовите с одного потока и не с
/// потока камеры.
public final class FaceFinder {

    public enum Failure: Error {
        case noModel
        case noBuffer(CVReturn)
        case noCopy(OSStatus)
    }

    /// Номера в сетке MediaPipe из 478 точек, порядок — как у FacePart в общем коде:
    /// глаза, углы рта, бока головы, губы, нос, подбородок, лоб.
    private static let mesh = [468, 473, 61, 291, 234, 454, 13, 14, 4, 152, 10]
    /// Модели хватает, а копировать дешевле. Мельче — дальние лица пропадут.
    private static let longSide = 1280

    private let landmarker: FaceLandmarker
    private let transfer: VTPixelTransferSession
    private var copy: CVPixelBuffer?
    private var lastMs = 0

    public init(maxFaces: Int) throws {
        guard let model = Bundle.module.path(forResource: "faces", ofType: "task") else { throw Failure.noModel }
        let options = FaceLandmarkerOptions()
        options.baseOptions.modelAssetPath = model
        options.baseOptions.delegate = .CPU
        options.runningMode = .video
        options.numFaces = maxFaces
        landmarker = try FaceLandmarker(options: options)

        var session: VTPixelTransferSession?
        let status = VTPixelTransferSessionCreate(allocator: nil, pixelTransferSessionOut: &session)
        guard let session else { throw Failure.noCopy(status) }
        transfer = session
    }

    deinit { VTPixelTransferSessionInvalidate(transfer) }

    /// - Parameter frame: кадр камеры в любом формате, лица стоят прямо. Его не меняем: модель смотрит на уменьшенную копию.
    /// - Returns: по 22 числа на лицо — x и y каждой точки в пикселях `frame`.
    public func find(in frame: CVPixelBuffer, at time: CMTime) throws -> [[Float]] {
        // время обязано расти, иначе MediaPipe бросает
        lastMs = max(lastMs + 1, Int(CMTimeGetSeconds(time) * 1000))
        let image = try MPImage(pixelBuffer: small(frame))
        let result = try landmarker.detect(videoFrame: image, timestampInMilliseconds: lastMs)
        let (width, height) = (Float(CVPixelBufferGetWidth(frame)), Float(CVPixelBufferGetHeight(frame)))
        return result.faceLandmarks.map { points in Self.mesh.flatMap { [points[$0].x * width, points[$0].y * height] } }
    }

    /// Уменьшенная копия в BGRA: другого вида MediaPipe не берёт.
    private func small(_ frame: CVPixelBuffer) throws -> CVPixelBuffer {
        let (width, height) = (CVPixelBufferGetWidth(frame), CVPixelBufferGetHeight(frame))
        let scale = min(1, Double(Self.longSide) / Double(max(width, height)))
        let (wide, high) = (Int(Double(width) * scale) & ~1, Int(Double(height) * scale) & ~1)
        if copy.map({ CVPixelBufferGetWidth($0) != wide || CVPixelBufferGetHeight($0) != high }) ?? true {
            copy = nil
            let attributes = [kCVPixelBufferIOSurfacePropertiesKey: [:] as CFDictionary] as CFDictionary
            let status = CVPixelBufferCreate(nil, wide, high, kCVPixelFormatType_32BGRA, attributes, &copy)
            guard copy != nil else { throw Failure.noBuffer(status) }
        }
        guard let copy else { throw Failure.noBuffer(kCVReturnError) }
        let status = VTPixelTransferSessionTransferImage(transfer, from: frame, to: copy)
        guard status == noErr else { throw Failure.noCopy(status) }
        return copy
    }
}
