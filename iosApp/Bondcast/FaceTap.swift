import BondcastFaces
import CoreMedia
import Shared

/// Кадры основной камеры — эффекту на лицах, а ему — точки лиц. Сам эффект рисует общий с Android код.
final class FaceTap: @unchecked Sendable {
    @Locked private var effects: FaceEffects?
    /// Модель общая с Android, в приложение её кладёт фаза Resources.
    private let finder = Bundle.main.path(forResource: "faces", ofType: "task").map { FaceFinder(model: $0) }
    /// Ошибка бывает на каждом кадре, а в журнале нужна одна.
    @Locked private var lastTrouble = ""

    func setEffects(_ effects: FaceEffects) {
        if finder == nil { NSLog("[Faces] в приложении нет faces.task, лица искать нечем") }
        self.effects = effects
    }

    /// Вернётся, когда кадр готов: с эффектом или как был. Время кадра не меняется.
    func draw(into sampleBuffer: CMSampleBuffer) {
        guard let effects, let pixels = sampleBuffer.imageBuffer else { return }
        let time = CMTimeConvertScale(sampleBuffer.presentationTimeStamp, timescale: 1_000_000_000, method: .default)
        effects.draw(frame: Unmanaged.passUnretained(pixels).toOpaque(), timeNs: time.value)
    }

    fileprivate func snap(_ frame: CVPixelBuffer, timeMs: Int) -> Bool {
        attempt { try finder?.snap(frame, timeMs: timeMs) } ?? false
    }

    fileprivate func find(into points: UnsafeMutableBufferPointer<Float>) -> Int {
        attempt { try finder?.find(into: points) } ?? -1
    }

    private func attempt<T>(_ work: () throws -> T?) -> T? {
        do {
            return try work()
        } catch {
            let trouble = String(describing: error)
            if trouble != lastTrouble { NSLog("[Faces] %@", trouble) }
            lastTrouble = trouble
            return nil
        }
    }
}

extension HaishinMediaBridge: BridgeFaces {

    func setFaceEffects(effects: FaceEffects) {
        faces.setEffects(effects)
    }

    func snapFaces(frame: UnsafeMutableRawPointer, timeMs: Int64) -> Bool {
        faces.snap(Unmanaged<CVPixelBuffer>.fromOpaque(frame).takeUnretainedValue(), timeMs: Int(timeMs))
    }

    func findFaces(points: UnsafeMutableRawPointer, maxFaces: Int32) -> Int32 {
        let count = Int(maxFaces) * FaceFinder.numbersPerFace
        let floats = UnsafeMutableBufferPointer(start: points.assumingMemoryBound(to: Float.self), count: count)
        return Int32(faces.find(into: floats))
    }
}
