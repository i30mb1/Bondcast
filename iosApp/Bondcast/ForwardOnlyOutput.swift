import AVFoundation
import HaishinKit

/// Не пускает в эфир кадры, у которых время шагнуло назад.
///
/// Так бывает при смене камеры: у тыловой со стабилизацией задержка больше, чем у фронтальной, и её первый кадр помечен на
/// 21 мс раньше последнего. Кодер и сервер такого не ждут. Стоит между микшером и эфиром, на каждое соединение — свой.
final class ForwardOnlyOutput: MediaMixerOutput, @unchecked Sendable {
    /// Шагнуло дальше — это сменились сами часы, и ждать их прежнего времени значило бы остановить картинку насовсем.
    private static let maxStepBack = 0.5

    let videoTrackId: UInt8? = UInt8.max
    let audioTrackId: UInt8? = UInt8.max

    private let target: any MediaMixerOutput
    private let lock = NSLock()
    private var last: Double?

    init(_ target: any MediaMixerOutput) { self.target = target }

    func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {
        await target.selectTrack(id, mediaType: mediaType)
    }

    func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {
        target.mixer(mixer, didOutput: buffer, when: when)
    }

    func mixer(_ mixer: MediaMixer, didOutput sampleBuffer: CMSampleBuffer) {
        let time = sampleBuffer.presentationTimeStamp.seconds
        let isNewer = lock.withLock {
            if let last, time <= last, last - time < Self.maxStepBack { return false }
            last = time
            return true
        }
        if isNewer { target.mixer(mixer, didOutput: sampleBuffer) }
    }
}
