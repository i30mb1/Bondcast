import AVFoundation

/// Вторая камера в том же сеансе съёмки.
///
/// Мимо HaishinKit: второй дорожкой он гнал бы её кадры через свои очереди, а нужен от неё один уменьшенный кадр. Уменьшает
/// его сама камера — на iPad это 5 % ядра против 29 %, если уменьшать самим.
final class InsetCamera: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate, @unchecked Sendable {
    /// Врезке хватает: чаще — только тепло.
    private static let maxFrameRate = 30.0

    let device: AVCaptureDevice
    private let picture: InsetPicture
    private let input: AVCaptureDeviceInput
    private let output = AVCaptureVideoDataOutput()
    private let connection: AVCaptureConnection
    private var size: CGSize?
    private let frames = DispatchQueue(label: "n7.bondcast.inset", qos: .userInteractive)
    /// Включение соединения держит вызвавшего до четверти секунды — ни экрану, ни кадрам ждать его нельзя.
    private static let switching = DispatchQueue(label: "n7.bondcast.inset.switch")

    init(_ device: AVCaptureDevice, into picture: InsetPicture) throws {
        self.device = device
        self.picture = picture
        input = try AVCaptureDeviceInput(device: device)
        guard let port = input.ports(for: .video, sourceDeviceType: device.deviceType, sourceDevicePosition: device.position).first else {
            throw InsetError.noPort
        }
        connection = AVCaptureConnection(inputPorts: [port], output: output)
        super.init()
        output.alwaysDiscardsLateVideoFrames = true
        output.setSampleBufferDelegate(self, queue: frames)
    }

    /// Звать внутри `beginConfiguration`/`commitConfiguration`.
    ///
    /// @param size размер врезки: 16:9 и не больше кадра камеры
    func attach(to session: AVCaptureSession, size: CGSize, frameRate: Double, orientation: AVCaptureVideoOrientation, isShown: Bool) throws {
        let rate = min(frameRate, Self.maxFrameRate)
        try setFormat(rate)
        // отказы здесь молчаливые: без проверки сеанс запустился бы без второй камеры, а экран считал бы, что она есть
        guard session.canAddInput(input) else { throw InsetError.refused }
        session.addInputWithNoConnections(input)
        guard session.canAddOutput(output) else { throw InsetError.refused }
        session.addOutputWithNoConnections(output)
        guard session.canAddConnection(connection) else { throw InsetError.refused }
        session.addConnection(connection)
        setOrientation(orientation)
        connection.isEnabled = isShown
        // после поворота: размер сверяется с ним, и несовпадение роняет приложение
        try setSize(size)
        try setFrameRate(rate)
    }

    func detach(from session: AVCaptureSession) {
        output.setSampleBufferDelegate(nil, queue: nil)
        if session.connections.contains(connection) { session.removeConnection(connection) }
        if session.inputs.contains(input) { session.removeInput(input) }
        if session.outputs.contains(output) { session.removeOutput(output) }
    }

    func setOrientation(_ orientation: AVCaptureVideoOrientation) {
        if connection.isVideoOrientationSupported { connection.videoOrientation = orientation }
    }

    /// Картинка и звук основной камеры не прерываются.
    ///
    /// Звать по очереди с остальными правками сеанса и дожидаться: внутри система пересобирает сеанс сама, и остановка его в этот
    /// миг роняет приложение.
    func setShown(_ shown: Bool) async {
        await withCheckedContinuation { done in
            Self.switching.async { [connection] in
                if connection.isEnabled != shown { connection.isEnabled = shown }
                done.resume()
            }
        }
    }

    /// Камеру вернули в сеанс после фона: размер выдачи соединение могло забыть.
    func onReturned() {
        guard let size, output.videoSettings[kCVPixelBufferWidthKey as String] as? Int != Int(size.width) else { return }
        try? setSize(size)
    }

    func holds(_ frameRate: Double) -> Bool { FrameRateGuard.holds(min(frameRate, Self.maxFrameRate), on: device) }

    /// Возврат входа в сеанс сбрасывает частоту к значению формата.
    func restoreFrameRate(_ frameRate: Double) {
        do {
            let rate = min(frameRate, Self.maxFrameRate)
            // QR-сканер открывает ту же камеру со своим форматом
            try setFormat(rate)
            try setFrameRate(rate)
        } catch {
            NSLog("[Inset] частота не встала: %@", String(describing: error))
        }
    }

    private func setFormat(_ rate: Double) throws {
        guard let format = MultiCamFormat.of(device, width: 1920, height: 1080, frameRate: rate)
            ?? MultiCamFormat.of(device, width: 1280, height: 720, frameRate: rate)
        else { throw InsetError.noFormat }
        guard device.activeFormat != format else { return }
        try device.lockForConfiguration()
        device.activeFormat = format
        device.unlockForConfiguration()
    }

    private func setSize(_ size: CGSize) throws {
        let full = device.activeFormat.formatDescription.dimensions
        let (width, height) = (Int(size.width), Int(size.height))
        // те же требования, что у системы: на нарушение она отвечает не ошибкой, а падением
        guard
            connection.isVideoOrientationSupported,
            width > 0, width * Int(full.height) == height * Int(full.width), width <= Int(full.width)
        else { throw InsetError.badSize }
        self.size = size
        output.videoSettings = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ]
    }

    private func setFrameRate(_ rate: Double) throws {
        let duration = CMTime(value: 100, timescale: CMTimeScale(100 * rate))
        try device.lockForConfiguration()
        defer { device.unlockForConfiguration() }
        guard device.activeFormat.supports(rate) else { throw InsetError.noFormat }
        device.activeVideoMinFrameDuration = duration
        device.activeVideoMaxFrameDuration = duration
        // система считает нагрузку по частоте формата, пока не сказано, что выше этой не поднимут
        input.videoMinFrameDurationOverride = duration
    }

    func captureOutput(_: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from _: AVCaptureConnection) {
        picture.take(sampleBuffer)
    }

    enum InsetError: Error {
        case noPort
        case noFormat
        case badSize
        case refused
        case tooHeavy
        case notStarted
    }
}

/// Формат съёмки для двух камер. Готовых наборов («1080p») такой сеанс не понимает, формат каждой камере ставят руками.
enum MultiCamFormat {
    /// С самой низкой частотой из подходящих: по ней система считает нагрузку.
    static func of(_ device: AVCaptureDevice, width: Int32, height: Int32, frameRate: Double) -> AVCaptureDevice.Format? {
        device.formats
            .filter {
                let size = $0.formatDescription.dimensions
                return $0.isMultiCamSupported && size.width == width && size.height == height && $0.supports(frameRate)
                    && $0.formatDescription.mediaSubType.rawValue == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
            }
            .min { $0.weight < $1.weight }
    }
}

private extension AVCaptureDevice.Format {
    /// Сперва частота, при равной — без склейки пикселей: она мылит картинку.
    var weight: Double { (videoSupportedFrameRateRanges.map(\.maxFrameRate).max() ?? 0) + (isVideoBinned ? 0.5 : 0) }

    func supports(_ frameRate: Double) -> Bool {
        videoSupportedFrameRateRanges.contains { $0.minFrameRate <= frameRate && frameRate <= $0.maxFrameRate }
    }
}
