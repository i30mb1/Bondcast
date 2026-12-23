import AVFoundation
import HaishinKit

/// Стоит между микшером и эфиром: звук пропускает всегда, а картинку может остановить.
///
/// Совсем не слать видео нельзя — OBS без него молчит, и зритель остаётся и без звука. Поэтому кодер получает один и
/// тот же кадр восемь раз в секунду, как на Android (StillPictureProcessor.kt). Превью к микшеру подключено отдельно
/// и остаётся живым.
///
/// На каждое соединение — свой: новое начинается с живой картинки.
final class FrameGate: MediaMixerOutput, @unchecked Sendable {
    /// Чуть меньше 1/8 с: иначе из-за дрожания меток вместо каждого третьего кадра уходил бы каждый четвёртый.
    private static let stillInterval = 0.115
    /// Шесть кадров AAC: столько хватает кодеру звука, чтобы выдать первый сжатый.
    private static let soundBeforePicture = 6 * 1024
    /// Дольше звука не ждём: микрофона может не быть.
    private static let maxWaitForSound = 0.5
    /// По 10 мс: 0,3 с хватает и камере на 5 к/с.
    private static let livePictureChecks = 30
    /// На столько кодер может отстать. Дальше кадры пропускаем: очередь росла бы без конца, а с ней задержка и память.
    private static let maxEncoderLag = 0.25
    /// Но раз в столько секунд кадр уходит всегда: иначе одна потерянная по дороге метка остановила бы картинку насовсем.
    private static let maxSkip = 0.5

    let videoTrackId: UInt8? = UInt8.max
    let audioTrackId: UInt8? = UInt8.max

    private let target: any MediaMixerOutput
    private let onSoundFormat: (AVAudioFormat) -> Void
    private let redrawnStep: () -> Double?
    private let lock = NSLock()

    private var isStill = false
    private var frozen: CMSampleBuffer?
    private var lastStillAt: Double?

    private var isWaitingForSound = false
    private var soundSamples = 0
    private var waitingSince: Double?

    private var lastPassedAt: Double?
    private var lastEncodedAt: Double?

    private var arrived = 0
    private var passed = 0

    private var soundFormat: AVAudioFormat?

    /// @param redrawnStep шаг кадров камеры, если картинку перерисовывает экран микшера; nil — кадры идут прямо с камеры
    /// @param onSoundFormat формат звука на входе кодера стал известен или сменился (подключили гарнитуру)
    init(
        _ target: any MediaMixerOutput,
        redrawnStep: @escaping () -> Double? = { nil },
        onSoundFormat: @escaping (AVAudioFormat) -> Void
    ) {
        self.target = target
        self.redrawnStep = redrawnStep
        self.onSoundFormat = onSoundFormat
    }

    func setStill(_ still: Bool) {
        lock.withLock {
            guard still != isStill else { return }
            isStill = still
            frozen = nil
            lastStillAt = nil
        }
    }

    /// Кодер взялся за кадр с этой меткой.
    func onEncoding(at time: Double) {
        lock.withLock { lastEncodedAt = time }
    }

    /// Сколько кадров ушло в кодер. Не растёт — камера молчит, например приложение свёрнуто.
    var passedPictures: Int { lock.withLock { passed } }

    /// Пошёл ли звук после [holdUntilSound].
    var hasSound: Bool { lock.withLock { soundSamples > 0 } }

    /// Даёт ли микшер кадры прямо сейчас: ждём следующий, а не вспоминаем прошлый.
    func hasLivePicture() async -> Bool {
        let before = lock.withLock { arrived }
        for _ in 0..<Self.livePictureChecks {
            try? await Task.sleep(nanoseconds: 10_000_000)
            if lock.withLock({ arrived }) != before { return true }
        }
        return false
    }

    /// Придержать картинку, пока не пойдёт звук. Звать перед публикацией.
    ///
    /// Упаковщик HaishinKit выбрасывает видео до первого сжатого звука. Кодер к этому времени уже выдал бы ключевой
    /// кадр, он пропал бы, и зритель ждал бы следующего до двух секунд.
    func holdUntilSound() {
        lock.withLock {
            isWaitingForSound = true
            soundSamples = 0
            waitingSince = nil
        }
    }

    func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {}

    func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {
        let isNewFormat = lock.withLock {
            soundSamples += Int(buffer.frameLength)
            guard buffer.format != soundFormat else { return false }
            soundFormat = buffer.format
            return true
        }
        if isNewFormat { onSoundFormat(buffer.format) }
        target.mixer(mixer, didOutput: buffer, when: when)
    }

    func mixer(_ mixer: MediaMixer, didOutput sampleBuffer: CMSampleBuffer) {
        let step = redrawnStep()
        let picture = lock.withLock {
            arrived += 1
            let picture = isHeld(sampleBuffer) || isRedrawn(sampleBuffer, step) || isLate(sampleBuffer) ? nil
                : isStill ? repeated(at: sampleBuffer) : sampleBuffer
            if picture != nil {
                passed += 1
                lastPassedAt = sampleBuffer.presentationTimeStamp.seconds
            }
            return picture
        }
        if let picture { target.mixer(mixer, didOutput: picture) }
    }

    private func isHeld(_ sampleBuffer: CMSampleBuffer) -> Bool {
        guard isWaitingForSound else { return false }
        let now = sampleBuffer.presentationTimeStamp.seconds
        let since = waitingSince ?? now
        waitingSince = since
        isWaitingForSound = soundSamples < Self.soundBeforePicture && now - since < Self.maxWaitForSound
        return isWaitingForSound
    }

    /// Прошлый кадр камеры, нарисованный ещё раз.
    ///
    /// С оверлеями микшер рисует в такт экрану, а на 60 Гц ровно 24 к/с не бывает: выходит 30, и каждый пятый кадр —
    /// повтор. Следующий, настоящий, приходил через 8 мс вместо 42, и движение дёргалось. Время кадра микшер считает
    /// от кадра камеры, поэтому повтор виден по шагу: он короче камерного.
    private func isRedrawn(_ sampleBuffer: CMSampleBuffer, _ step: Double?) -> Bool {
        let now = sampleBuffer.presentationTimeStamp.seconds
        // часы могли шагнуть назад — картинка из-за этого не должна встать
        guard let step, let lastPassedAt, now >= lastPassedAt else { return false }
        return now - lastPassedAt < step * 0.9
    }

    /// Кодер не успевает: телефон перегрет или экран пишет другая программа.
    private func isLate(_ sampleBuffer: CMSampleBuffer) -> Bool {
        let now = sampleBuffer.presentationTimeStamp.seconds
        guard let lastPassedAt, let lastEncodedAt, now >= lastPassedAt else { return false }
        return lastPassedAt - lastEncodedAt > Self.maxEncoderLag && now - lastPassedAt < Self.maxSkip
    }

    /// Запомненный кадр со временем нынешнего; nil — ещё рано.
    private func repeated(at current: CMSampleBuffer) -> CMSampleBuffer? {
        let now = current.presentationTimeStamp.seconds
        // часы могли шагнуть назад (сменился источник кадров) — картинка из-за этого не должна встать насовсем
        if let lastStillAt, now >= lastStillAt, now - lastStillAt < Self.stillInterval { return nil }
        lastStillAt = now
        let source = frozen ?? current
        frozen = source
        guard let pixels = source.imageBuffer, let format = source.formatDescription else { return nil }
        var timing = CMSampleTimingInfo(
            duration: current.duration, presentationTimeStamp: current.presentationTimeStamp, decodeTimeStamp: .invalid
        )
        var copy: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(
            allocator: nil, imageBuffer: pixels, formatDescription: format, sampleTiming: &timing, sampleBufferOut: &copy
        )
        return copy
    }
}
