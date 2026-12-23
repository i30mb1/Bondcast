import AVFoundation
import HaishinKit

/// Настройки кодеров эфира. Их меняют с разных потоков автобитрейт, лестница разрешений и «голос вперёд».
///
/// Поток получает их через [apply] и читает последние уже на своём акторе. Снимок, переданный отдельной Task, мог
/// прийти после следующей смены и вернуть старый размер кадра.
final class EncoderSettings: @unchecked Sendable {
    /// Кодер тратит лишний битрейт и на стоящую картинку — дорисовывает её. Предел тот же, что на Android.
    private static let stillBitRate = 150_000

    private let lock = NSLock()
    private var video = VideoCodecSettings()
    private var audio = AudioCodecSettings()
    private var isStill = false
    /// Кадр из настроек. Оверлеи нарисованы в его пикселях, и экран микшера при смене размера остаётся таким же.
    private var full = VideoCodecSettings().videoSize
    /// Битрейт звука, с которым начинается каждое соединение.
    private var fullAudioBitRate = AudioCodecSettings.defaultBitRate
    private var wantedAudioBitRate = AudioCodecSettings.defaultBitRate
    /// Что берёт кодер звука при нынешнем формате микрофона; пусто — формат ещё неизвестен.
    private var audioBitRates: [Int] = []

    var fullSize: CGSize { lock.withLock { full } }

    var videoCodec: VideoCodecType? { lock.withLock { video.codec } }

    /// С каким битрейтом звук идёт на самом деле.
    var audioBitRate: Int { lock.withLock { audio.bitRate } }

    func configure(video: VideoCodecSettings, audioBitRate: Int) {
        lock.withLock {
            self.video = video
            full = video.videoSize
            fullAudioBitRate = audioBitRate
            reset()
        }
    }

    /// Новое соединение: полный кадр, обычный звук, живая картинка.
    func restart() {
        lock.withLock { reset() }
    }

    func setVideoBitRate(_ bitRate: Int) {
        lock.withLock { video.bitRate = bitRate }
    }

    func setVideoSize(_ size: CGSize) {
        lock.withLock { video.videoSize = size }
    }

    func setStill(_ still: Bool) {
        lock.withLock { isStill = still }
    }

    /// Чего просят и что взял кодер: в стерео AAC, например, не опускается ниже 64 кбит/с.
    func setAudioBitRate(_ bitRate: Int) -> Int {
        lock.withLock {
            wantedAudioBitRate = bitRate
            return acceptAudioBitRate()
        }
    }

    func onSoundFormat(_ format: AVAudioFormat) -> (wanted: Int, taken: Int) {
        let available = Self.bitRates(for: format)
        return lock.withLock {
            audioBitRates = available
            return (wantedAudioBitRate, acceptAudioBitRate())
        }
    }

    /// @param codecFactory кто кодирует видео. Указывать всегда: без имени реестр отдаёт первую зарегистрированную
    /// фабрику, и RTMP получил бы кодер для SRT
    func apply<Stream: StreamConvertible>(to stream: isolated Stream, codecFactory: String) throws {
        let (video, audio) = lock.withLock {
            var video = self.video
            video.codecFactoryIdentifier = codecFactory
            if isStill { video.bitRate = min(video.bitRate, Self.stillBitRate) }
            return (video, self.audio)
        }
        try stream.setVideoSettings(video)
        try stream.setAudioSettings(audio)
    }

    private func reset() {
        video.videoSize = full
        isStill = false
        wantedAudioBitRate = fullAudioBitRate
        _ = acceptAudioBitRate()
    }

    private func acceptAudioBitRate() -> Int {
        let wanted = wantedAudioBitRate
        // Выбираем сами: HaishinKit тоже подтянет битрейт к доступному, но наружу вернёт запрошенный
        audio.bitRate = audioBitRates.min { abs($0 - wanted) < abs($1 - wanted) } ?? wanted
        return audio.bitRate
    }

    /// Битрейты AAC той же частоты и числа каналов, что у [format]: так же кодер настраивает HaishinKit.
    private static func bitRates(for format: AVAudioFormat) -> [Int] {
        let aac: [String: Any] = [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: format.sampleRate,
            AVNumberOfChannelsKey: format.channelCount,
        ]
        guard
            let output = AVAudioFormat(settings: aac),
            let converter = AVAudioConverter(from: format, to: output)
        else { return [] }
        return converter.applicableEncodeBitRates?.map(\.intValue) ?? []
    }
}
