import CoreMedia
import HaishinKit

/// Кодер для SRT, у которого кадр можно менять посреди эфира.
///
/// Упаковщик HaishinKit на каждое новое описание потока добавляет в PMT ещё одну запись с тем же PID и сбрасывает
/// счётчик пакетов: с 32-й смены таблица не влезает в пакет и бьётся. Поэтому описание (VPS/SPS/PPS) едет в самом
/// ключевом кадре, а упаковщик всегда видит одно и то же пустое — для него формат не меняется.
///
/// Только для SRT: в RTMP описание потока уходит отдельным сообщением, и пустое там сломало бы картинку.
final class InBandCodecFactory: VideoCodecFactory, @unchecked Sendable {
    static let shared = InBandCodecFactory()

    let identifier = "bondcast.inband"
    let capabilities = VideoCodecCapabilities(encoding: [.h264, .hevc])

    private static let registration = Task { try await VideoCodecRegistry.shared.register(shared) }

    private let lock = NSLock()
    private weak var last: InBandCodec?
    private var firstKeyListener: ((CGSize) -> Void)?
    private var encodingListener: ((Double) -> Void)?
    private var firstKeySeen = false
    /// С этой минуты эфир идёт без картинки: время видео упаковщик считает от неё.
    private var soundOnlySince: Double?

    /// До первых настроек потока. Повторный вызов ничего не делает: второй раз реестр ту же фабрику не примет.
    static func register() async throws { try await registration.value }

    /// Первый ключевой кадр каждого нового кодера отдан упаковщику. Зовётся с потока кодера.
    func onFirstKey(_ listener: @escaping (CGSize) -> Void) {
        lock.withLock { firstKeyListener = listener }
    }

    /// Кодер взялся за кадр с такой меткой времени. По ней видно, успевает ли он.
    func onEncoding(_ listener: @escaping (Double) -> Void) {
        lock.withLock { encodingListener = listener }
    }

    /// Новое соединение: кадры прошлого дослать некуда, а его кодер может и не ответить.
    func forgetPrevious() {
        lock.withLock {
            last = nil
            firstKeySeen = false
            soundOnlySince = nil
        }
    }

    /// Дал ли кодер хоть один кадр после [forgetPrevious].
    var hasPicture: Bool { lock.withLock { firstKeySeen } }

    fileprivate func encoding(at time: Double) {
        lock.withLock { encodingListener }?(time)
    }

    /// Можно ли отдать кадр упаковщику.
    ///
    /// Занятый кодер мог взять кадр до [placeholder], а вернуть после. Такая метка раньше начала отсчёта, она ушла бы в
    /// минус и обернулась на 26 часов вперёд. Поэтому после заглушки картинка начинается со свежего ключевого кадра.
    fileprivate func accepts(_ encoded: CMSampleBuffer) -> Bool {
        lock.withLock {
            guard let since = soundOnlySince else { return true }
            // запас на переставленные кадры: их метки бывают чуть раньше ключевого
            guard encoded.isKeyFrame, encoded.presentationTimeStamp.seconds > since + 0.1 else { return false }
            soundOnlySince = nil
            return true
        }
    }

    /// Сжатый «кадр» вовсе без данных: в поток не попадает ничего, но упаковщик узнаёт формат видео и начинает его отсчёт.
    ///
    /// Нужен, если эфир начинается без камеры (переподключились свёрнутыми). Иначе упаковщик не выпускает и звук, а время
    /// каждой дорожки считает от её первого кадра: приди камера через минуту, картинка отстала бы от звука на эту минуту.
    /// С данными нельзя: SRS отдал бы их зрителю раньше описания потока, и картинки у того уже не было бы.
    static func placeholder(_ codec: VideoCodecType, at time: CMTime) -> CMSampleBuffer? {
        shared.lock.withLock { shared.soundOnlySince = time.seconds }
        guard let format = blankFormat(codec) else { return nil }
        var timing = CMSampleTimingInfo(duration: .invalid, presentationTimeStamp: time, decodeTimeStamp: .invalid)
        var result: CMSampleBuffer?
        CMSampleBufferCreateReady(
            allocator: nil, dataBuffer: nil, formatDescription: format, sampleCount: 1,
            sampleTimingEntryCount: 1, sampleTimingArray: &timing,
            sampleSizeEntryCount: 0, sampleSizeArray: nil, sampleBufferOut: &result
        )
        return result
    }

    /// Размер в описании ни на что не влияет, а одинаковый не даёт упаковщику заметить смену.
    fileprivate static func blankFormat(_ codec: VideoCodecType) -> CMFormatDescription? {
        var format: CMFormatDescription?
        CMVideoFormatDescriptionCreate(
            allocator: nil, codecType: codec.rawValue, width: 16, height: 16, extensions: nil, formatDescriptionOut: &format
        )
        return format
    }

    func make(
        _ codec: VideoCodecType,
        operation: VideoCodecOperation,
        configuration: VideoCodecConfiguration
    ) throws -> any VideoCodecConvertible {
        let base = try VideoToolboxCodecFactory().make(codec, operation: operation, configuration: configuration)
        let next = try InBandCodec(base, codec: codec) { [weak self] in
            guard let self else { return }
            let listener = lock.withLock {
                self.firstKeySeen = true
                return self.firstKeyListener
            }
            listener?(configuration.videoSize)
        }
        let previous = lock.withLock {
            defer { last = next }
            return last
        }
        // HaishinKit зовёт make раньше, чем глушит вывод прежнего кодера: его кадры в полёте ещё успевают уйти,
        // а без этого на стыке пропадало бы до четырёх
        try? previous?.finish { _ in }
        return next
    }
}

/// Штатный кодер VideoToolbox, у которого описание потока уезжает внутри ключевых кадров.
///
/// Работает на своей очереди. Аппаратный кодер один на всё устройство, и если его занял кто-то ещё (запись экрана),
/// вызов может не возвращаться десятки секунд. На акторе потока вместе с картинкой вставали бы звук и остановка эфира.
private final class InBandCodec: VideoCodecConvertible, @unchecked Sendable {
    /// Кадр опоздал: картинка стоит, см. [FrameGate], или микшер с оверлеями пропустил один. Обычный шаг — 42 мс, а
    /// перестановка через два шага укладывается в запас HaishinKit, 100 мс, пока каждый не длиннее 50.
    private static let rareGap = 0.06
    /// Столько ждём последние кадры при смене размера. Обычно хватает 30 мс.
    private static let maxDrain = 0.3

    private let queue = DispatchQueue(label: "bondcast.video-encoder", qos: .userInitiated)
    @Locked private var isOver = false
    private let base: any VideoCodecConvertible
    private let blankFormat: CMFormatDescription
    private let onFirstKey: () -> Void
    private let lock = NSLock()
    private var firstKeySeen = false
    private var lastInput: Double?

    init(_ base: any VideoCodecConvertible, codec: VideoCodecType, onFirstKey: @escaping () -> Void) throws {
        guard let format = InBandCodecFactory.blankFormat(codec) else { throw VideoCodecError.invalidConfiguration }
        self.base = base
        self.blankFormat = format
        self.onFirstKey = onFirstKey
    }

    func convert(_ sampleBuffer: CMSampleBuffer, output: @escaping VideoCodecOutputHandler) throws {
        perform("кадр не сжат") { try $0.encode(sampleBuffer, output: output) }
    }

    func update(_ configuration: VideoCodecConfiguration) throws {
        perform("настройки не применены") { try $0.base.update(configuration) }
    }

    func finish(output: VideoCodecOutputHandler) throws {
        let done = DispatchSemaphore(value: 0)
        perform("кадры не дошли") {
            defer { done.signal() }
            try $0.base.finish { _ in }
        }
        _ = done.wait(timeout: .now() + Self.maxDrain)
    }

    func invalidate() {
        isOver = true
        queue.async { [base] in base.invalidate() }
    }

    private func perform(_ failure: String, _ action: @escaping (InBandCodec) throws -> Void) {
        queue.async { [self] in
            do { try action(self) } catch { NSLog("[Codec] %@: %@", failure, String(describing: error)) }
        }
    }

    private func encode(_ sampleBuffer: CMSampleBuffer, output: @escaping VideoCodecOutputHandler) throws {
        guard !isOver else { return }
        let now = sampleBuffer.presentationTimeStamp.seconds
        InBandCodecFactory.shared.encoding(at: now)
        let isRare = lastInput.map { now - $0 > Self.rareGap } ?? false
        lastInput = now
        // HEVC переставляет кадры и держит их у себя: на редких показ обгонял бы декодирование, а на восьми в секунду
        // картинка опаздывала бы на полсекунды — поэтому такие выталкиваем по одному
        if isRare { try? base.finish { _ in } }
        defer { if isRare { try? base.finish { _ in } } }
        try base.convert(sampleBuffer) { [self] encoded in
            guard let packed = encoded.withParameterSetsInside(as: blankFormat) else {
                NSLog("[Codec] сжатый кадр не переупакован и пропущен")
                return
            }
            if InBandCodecFactory.shared.accepts(encoded) { output(packed) }
            guard encoded.isKeyFrame else { return }
            let isFirst = lock.withLock {
                defer { firstKeySeen = true }
                return !firstKeySeen
            }
            if isFirst { onFirstKey() }
        }
    }
}

private extension CMSampleBuffer {
    var isKeyFrame: Bool {
        let list = CMSampleBufferGetSampleAttachmentsArray(self, createIfNecessary: false) as? [NSDictionary]
        return list?.first?[kCMSampleAttachmentKey_NotSync] == nil
    }

    /// Тот же сжатый кадр с другим описанием; у ключевого VPS/SPS/PPS стоят перед картинкой.
    func withParameterSetsInside(as format: CMFormatDescription) -> CMSampleBuffer? {
        guard let source = formatDescription, var body = dataBuffer else { return nil }
        let isKey = isKeyFrame
        if isKey {
            guard let joined = Self.join(source.parameterSets.map { Data($0) }, body) else { return nil }
            body = joined
        }
        var timing = CMSampleTimingInfo(
            duration: duration, presentationTimeStamp: presentationTimeStamp, decodeTimeStamp: decodeTimeStamp
        )
        var size = CMBlockBufferGetDataLength(body)
        var result: CMSampleBuffer?
        CMSampleBufferCreateReady(
            allocator: nil, dataBuffer: body, formatDescription: format, sampleCount: 1,
            sampleTimingEntryCount: 1, sampleTimingArray: &timing,
            sampleSizeEntryCount: 1, sampleSizeArray: &size, sampleBufferOut: &result
        )
        guard let result else { return nil }
        if !isKey {
            let list = CMSampleBufferGetSampleAttachmentsArray(result, createIfNecessary: true) as? [NSMutableDictionary]
            list?.first?[kCMSampleAttachmentKey_NotSync] = kCFBooleanTrue
        }
        return result
    }

    /// Каждому набору — 4 байта длины впереди, как у остальных NAL в кадре.
    private static func join(_ parameterSets: [Data], _ picture: CMBlockBuffer) -> CMBlockBuffer? {
        var head = Data()
        for set in parameterSets {
            withUnsafeBytes(of: UInt32(set.count).bigEndian) { head.append(contentsOf: $0) }
            head.append(set)
        }
        let pictureSize = CMBlockBufferGetDataLength(picture)
        let total = head.count + pictureSize
        var joined: CMBlockBuffer?
        guard
            CMBlockBufferCreateWithMemoryBlock(
                allocator: nil, memoryBlock: nil, blockLength: total, blockAllocator: nil, customBlockSource: nil,
                offsetToData: 0, dataLength: total, flags: kCMBlockBufferAssureMemoryNowFlag, blockBufferOut: &joined
            ) == kCMBlockBufferNoErr,
            let joined
        else { return nil }
        var start: UnsafeMutablePointer<CChar>?
        guard
            CMBlockBufferGetDataPointer(
                joined, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: nil, dataPointerOut: &start
            ) == kCMBlockBufferNoErr,
            let start
        else { return nil }
        head.copyBytes(to: UnsafeMutableRawBufferPointer(start: start, count: head.count))
        guard
            CMBlockBufferCopyDataBytes(
                picture, atOffset: 0, dataLength: pictureSize, destination: start + head.count
            ) == kCMBlockBufferNoErr
        else { return nil }
        return joined
    }
}
