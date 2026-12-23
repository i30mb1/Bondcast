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
    var videoTrackId: UInt8? = UInt8.max
    var audioTrackId: UInt8?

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
        Task { @MainActor in
            guard self.isFeeding else { return }
            sampleBuffer.displayImmediately()
            self.reviveLayer()
            self.layer.enqueue(sampleBuffer)
        }
    }

    nonisolated func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {}

    nonisolated func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {}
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
