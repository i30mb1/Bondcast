import AVFoundation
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
final class PreviewView: UIView {

    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }

    override var layer: AVSampleBufferDisplayLayer { super.layer as! AVSampleBufferDisplayLayer }

    /// Кадр эфира вписан целиком, как на Android: стример видит то, что видят зрители.
    var videoGravity: AVLayerVideoGravity = .resizeAspect {
        didSet { layer.videoGravity = videoGravity }
    }

    // Вне главного потока: их спрашивают на каждый кадр, и с занятым экраном эфир ждал бы вместе с ним
    private nonisolated let feeding = Locked(wrappedValue: true)
    private nonisolated let mirrored = Locked(wrappedValue: false)

    /// Показывать кадры или нет. Выключенное превью не тратит ни отрисовку, ни передачу кадра.
    nonisolated var isFeeding: Bool {
        get { feeding.wrappedValue }
        set { feeding.wrappedValue = newValue }
    }

    /// Фронтальную камеру стример видит зеркальной — как в зеркале. В эфир уходит незеркальный кадр.
    /// Экран повернётся не сразу, а вместе со следующим кадром, см. [show].
    nonisolated var isMirrored: Bool {
        get { mirrored.wrappedValue }
        set { mirrored.wrappedValue = newValue }
    }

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

    /// Свернули приложение — система отбирает у слоя отрисовку, и сам он не оживает: молча выбрасывает кадры,
    /// и превью чёрное до перезапуска. Возвращает его только сброс.
    private func reviveLayer() {
        guard layer.status == .failed || layer.requiresFlushToResumeDecoding else { return }
        NSLog("[Preview] слой остановился, сбрасываем: %@", String(describing: layer.error))
        layer.flush()
    }

    private func turn(_ isMirrored: Bool) {
        let transform = isMirrored ? CGAffineTransform(scaleX: -1, y: 1) : .identity
        if layer.affineTransform() != transform { layer.setAffineTransform(transform) }
    }

    /// @param isMirrored показать зеркально. Приходит с кадром, потому что надписи в нём уже под это развёрнуты: повернись экран раньше,
    /// застывший при смене камеры кадр показал бы их задом наперёд.
    nonisolated func show(_ sampleBuffer: CMSampleBuffer, isMirrored: Bool) {
        guard waiting.put((sampleBuffer, isMirrored)) else { return }
        Task { @MainActor in
            guard let (sampleBuffer, isMirrored) = self.waiting.take(), self.isFeeding else { return }
            sampleBuffer.displayImmediately()
            self.reviveLayer()
            self.turn(isMirrored)
            self.layer.enqueue(sampleBuffer)
        }
    }
}

private final class LatestFrame: @unchecked Sendable {
    private let lock = NSLock()
    private var frame: (CMSampleBuffer, Bool)?

    /// @return true — прошлый уже забрали, и за этим надо прийти
    func put(_ next: (CMSampleBuffer, Bool)) -> Bool {
        lock.withLock {
            defer { frame = next }
            return frame == nil
        }
    }

    func take() -> (CMSampleBuffer, Bool)? {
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
