import AVFoundation
import HaishinKit
import UIKit

/// Превью эфира: показывает кадр и служит источником для «картинки в картинке».
///
/// Почему не `MTHKView` из HaishinKit: тот на каждый кадр делает `makeCIImage` и полный проход
/// Core Image в Metal — второй полнокадровый проход поверх микшерного, 24 раза в секунду.
/// `AVSampleBufferDisplayLayer` принимает кадр как есть.
///
/// Почему не `PiPHKView` из HaishinKit: он кладёт кадры в слой без пометки «показать сразу»,
/// и слой выстраивает их по временным меткам — картинка на экране заметно отстаёт.
/// Пометка снимает отставание; так же сделано в Moblin.
final class PreviewView: UIView, MediaMixerOutput {

    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }

    override var layer: AVSampleBufferDisplayLayer { super.layer as! AVSampleBufferDisplayLayer }

    /// Кадр эфира вписан целиком, как на Android: стример видит то, что видят зрители.
    var videoGravity: AVLayerVideoGravity = .resizeAspect {
        didSet { layer.videoGravity = videoGravity }
    }

    /// Показывать кадры или нет. Выключенное превью не тратит ни отрисовку, ни передачу кадра.
    var isFeeding = true

    // MediaMixerOutput: берём смикшированное видео, звук превью не нужен
    // Неизменяемые и вне главного потока: микшер спрашивает их на каждый кадр, и с занятым экраном ждал бы он вместе с эфиром
    nonisolated let videoTrackId: UInt8? = UInt8.max
    nonisolated let audioTrackId: UInt8? = nil

    /// Кадр, до которого экран ещё не дошёл. Один: очередь из них забрала бы у камеры все буферы.
    private nonisolated let waiting = LatestFrame()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        layer.backgroundColor = UIColor.black.cgColor
        layer.videoGravity = videoGravity
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
    }

    /// Фронтальную камеру стример видит зеркальной — как в зеркале. В эфир уходит незеркальный кадр.
    func setMirrored(_ mirrored: Bool) {
        layer.setAffineTransform(mirrored ? CGAffineTransform(scaleX: -1, y: 1) : .identity)
    }

    /// Свернули приложение — система отбирает у слоя отрисовку, и сам он не оживает: молча выбрасывает кадры,
    /// и превью чёрное до перезапуска. Возвращает его только сброс.
    private func reviveLayer() {
        guard layer.status == .failed || layer.requiresFlushToResumeDecoding else { return }
        NSLog("[Preview] слой остановился, сбрасываем: %@", String(describing: layer.error))
        layer.flush()
    }

    nonisolated func mixer(_ mixer: MediaMixer, didOutput sampleBuffer: CMSampleBuffer) {
        guard waiting.put(sampleBuffer) else { return }
        Task { @MainActor in
            guard let sampleBuffer = self.waiting.take(), self.isFeeding else { return }
            sampleBuffer.displayImmediately()
            self.reviveLayer()
            self.layer.enqueue(sampleBuffer)
        }
    }

    nonisolated func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {}

    nonisolated func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {}
}

private final class LatestFrame: @unchecked Sendable {
    private let lock = NSLock()
    private var frame: CMSampleBuffer?

    /// @return true — прошлый уже забрали, и за этим надо прийти
    func put(_ next: CMSampleBuffer) -> Bool {
        lock.withLock {
            defer { frame = next }
            return frame == nil
        }
    }

    func take() -> CMSampleBuffer? {
        lock.withLock {
            defer { frame = nil }
            return frame
        }
    }
}

private extension CMSampleBuffer {
    /// «Показать сразу», без очереди по временным меткам — иначе живое превью отстаёт.
    func displayImmediately() {
        guard
            let attachments = CMSampleBufferGetSampleAttachmentsArray(self, createIfNecessary: true),
            CFArrayGetCount(attachments) > 0
        else { return }
        let first = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
        CFDictionarySetValue(
            first,
            Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
            Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
        )
    }
}
