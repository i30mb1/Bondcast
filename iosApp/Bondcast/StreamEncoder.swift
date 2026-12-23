import CoreMedia
import Foundation
import HaishinKit
import UIKit
import VideoToolbox

/// Кодер VideoToolbox, который отдаёт кадры в том порядке, в каком они пришли с камеры.
///
/// Штатный кодер HaishinKit для HEVC включает перестановку кадров и отключить её не даёт. С ней картинка выходит из
/// кодера позже звука на 0,1–0,3 с. SRS с обычными настройками принимает разницу больше 250 мс за сбой и переписывает
/// время: звук и картинка у зрителя скачут по нескольку раз в секунду. И задержка эфира больше на эти же кадры.
///
/// Остальные настройки те же, что ставит HaishinKit. Вызовы — по одному, с одной очереди, см. [InBandCodec].
final class StreamEncoder: VideoCodecConvertible, @unchecked Sendable {
    enum Failure: Error { case create(OSStatus), prepare(OSStatus), encode(OSStatus) }

    private let codec: VideoCodecType
    private var configuration: VideoCodecConfiguration
    private var session: VTCompressionSession?
    private var inputFormat: CMFormatDescription?
    /// Приложение было свёрнуто: сессию кодера система в фоне могла испортить молча.
    @Locked private var isStale = false
    private var observer: NSObjectProtocol?

    init(_ codec: VideoCodecType, _ configuration: VideoCodecConfiguration) {
        self.codec = codec
        self.configuration = configuration
        observer = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification, object: nil, queue: nil
        ) { [weak self] _ in self?.isStale = true }
    }

    deinit {
        if let observer { NotificationCenter.default.removeObserver(observer) }
        close()
    }

    func convert(_ sampleBuffer: CMSampleBuffer, output: @escaping VideoCodecOutputHandler) throws {
        guard let picture = sampleBuffer.imageBuffer, let format = sampleBuffer.formatDescription else {
            throw VideoCodecError.invalidInput
        }
        if isStale || format != inputFormat { close() }
        isStale = false
        inputFormat = format
        do {
            try encode(picture, sampleBuffer, output)
        } catch Failure.encode {
            // сессия умерла (её отобрала система) — кадр сожмёт новая
            close()
            try encode(picture, sampleBuffer, output)
        }
    }

    func update(_ configuration: VideoCodecConfiguration) throws {
        let previous = self.configuration
        self.configuration = configuration
        guard let session, configuration != previous else { return }
        var bitRateOnly = previous
        bitRateOnly.bitRate = configuration.bitRate
        guard bitRateOnly == configuration else {
            close()
            return
        }
        let status = VTSessionSetProperties(session, propertyDictionary: Self.rate(configuration.bitRate) as CFDictionary)
        // часть настроек могла примениться — проще собрать кодер заново
        if status != noErr { close() }
    }

    func finish(output _: VideoCodecOutputHandler) throws {
        guard let session else { return }
        let status = VTCompressionSessionCompleteFrames(session, untilPresentationTimeStamp: .invalid)
        if status != noErr { throw Failure.encode(status) }
    }

    func invalidate() { close() }

    private func close() {
        if let session { VTCompressionSessionInvalidate(session) }
        session = nil
    }

    private func encode(_ picture: CVImageBuffer, _ source: CMSampleBuffer, _ output: @escaping VideoCodecOutputHandler) throws {
        let session = try self.session ?? open()
        self.session = session
        let status = VTCompressionSessionEncodeFrame(
            session, imageBuffer: picture, presentationTimeStamp: source.presentationTimeStamp, duration: source.duration,
            frameProperties: nil, infoFlagsOut: nil
        ) { _, _, encoded in
            if let encoded { output(encoded) }
        }
        if status != noErr { throw Failure.encode(status) }
    }

    private func open() throws -> VTCompressionSession {
        var session: VTCompressionSession?
        let created = VTCompressionSessionCreate(
            allocator: nil, width: Int32(configuration.videoSize.width), height: Int32(configuration.videoSize.height),
            codecType: codec.rawValue, encoderSpecification: nil, imageBufferAttributes: nil, compressedDataAllocator: nil,
            outputCallback: nil, refcon: nil, compressionSessionOut: &session
        )
        guard created == noErr, let session else { throw Failure.create(created) }
        var status = VTSessionSetProperties(session, propertyDictionary: options() as CFDictionary)
        if status == noErr { status = VTCompressionSessionPrepareToEncodeFrames(session) }
        guard status == noErr else {
            VTCompressionSessionInvalidate(session)
            throw Failure.prepare(status)
        }
        return session
    }

    private func options() -> [CFString: Any] {
        var options: [CFString: Any] = [
            kVTCompressionPropertyKey_RealTime: true,
            kVTCompressionPropertyKey_AllowFrameReordering: false,
            kVTCompressionPropertyKey_ProfileLevel: codec == .hevc
                ? kVTProfileLevel_HEVC_Main_AutoLevel : kVTProfileLevel_H264_Baseline_AutoLevel,
            kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration: configuration.maxKeyFrameIntervalDuration,
            kVTCompressionPropertyKey_ExpectedFrameRate: configuration.expectedFrameRate,
            kVTCompressionPropertyKey_PixelTransferProperties: [
                kVTPixelTransferPropertyKey_ScalingMode: kVTScalingMode_Trim,
            ],
        ]
        options.merge(Self.rate(configuration.bitRate)) { $1 }
        // цвета — как у камеры, иначе зритель увидел бы их другими
        for (source, target) in [
            (kCMFormatDescriptionExtension_ColorPrimaries, kVTCompressionPropertyKey_ColorPrimaries),
            (kCMFormatDescriptionExtension_TransferFunction, kVTCompressionPropertyKey_TransferFunction),
            (kCMFormatDescriptionExtension_YCbCrMatrix, kVTCompressionPropertyKey_YCbCrMatrix),
        ] {
            if let inputFormat, let value = CMFormatDescriptionGetExtension(inputFormat, extensionKey: source) {
                options[target] = value
            }
        }
        return options
    }

    /// Средний битрейт и потолок за секунду: в полтора раза больше.
    private static func rate(_ bitRate: Int) -> [CFString: Any] {
        [
            kVTCompressionPropertyKey_AverageBitRate: bitRate,
            kVTCompressionPropertyKey_DataRateLimits: [Double(bitRate) / 8 * 1.5, 1.0],
        ]
    }
}
