import AVFoundation
import AVKit
import CoreImage
import HaishinKit
import Network
import RTMPHaishinKit
import Shared
import SRTHaishinKit
import UIKit
import VideoToolbox

/// Видеотракт iOS на HaishinKit: камера → VideoToolbox → MPEG-TS → SRT (или RTMP в Twitch).
///
/// Только «везёт кадры». Когда подключаться, с каким битрейтом и куда (при бондинге — на
/// 127.0.0.1, во вход srtla-клиента), решает общий с Android код: StreamController и ABR.
///
/// Kotlin зовёт методы с любого потока и ждёт ответа в колбэке, поэтому каждый метод
/// запускает Task и отвечает из него ровно один раз.
final class HaishinMediaBridge: NSObject, MediaBridge {

    private let mixer = MediaMixer()
    /// Один вид и на экран, и как источник «картинки в картинке»: второй приёмник кадров
    /// обошёлся бы лишним полнокадровым проходом 24 раза в секунду.
    private let preview = PreviewView(frame: .zero)
    /// Живёт, пока идёт эфир: держит приложение выполняющимся в фоне.
    private var pipController: AVPictureInPictureController?

    private var srtConnection: SRTConnection?
    private var srtStream: SRTStream?
    private var rtmpConnection: RTMPConnection?
    private var rtmpStream: RTMPStream?

    private var videoSettings = VideoCodecSettings()
    private var audioSettings = AudioCodecSettings()
    private var frameRate: Double = 30
    private var currentCamera: AVCaptureDevice?
    /// Следит, чтобы система не вернула камере частоту формата; у каждой камеры свой.
    @MainActor
    private var frameRateGuard: FrameRateGuard?
    private var microphoneAttached = false
    /// Аудиосессия поднята — повторно не трогаем, она общая на всё приложение.
    private var audioSessionActive = false
    /// Ориентация, уже отданная микшеру; nil — ещё ни разу, значит ставим и при неизвестной.
    @MainActor
    private var appliedOrientation: AVCaptureVideoOrientation?

    /// Последний снимок статистики: Kotlin спрашивает синхронно, а HaishinKit отдаёт её async.
    private var cachedStats: BridgeStats?
    private var watcher: Task<Void, Never>?
    private var onDisconnected: ((String?) -> Void)?
    /// Отключение по просьбе контроллера — не обрыв, сообщать о нём не надо.
    private var closingOnPurpose = false
    /// Соединение через сотовую — держит сотовые данные включёнными, пока идёт бондинг.
    private var cellularWake: NWConnection?
    /// Слой оверлеев поверх камеры; живёт на ScreenActor, как всё в mixer.screen.
    private let overlay = OverlayLayer()

    override init() {
        super.init()
        Task { @MainActor in
            // Без этого UIDevice.orientation всегда .unknown, а уведомление о повороте не приходит:
            // кадр так и остался бы в той ориентации, что выставлена при запуске.
            UIDevice.current.beginGeneratingDeviceOrientationNotifications()
            await self.mixer.addOutput(self.preview)
            await self.applyOrientation()
        }
        NotificationCenter.default.addObserver(
            forName: UIDevice.orientationDidChangeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            Task { await self?.applyOrientation() }
        }
        // Звонок или будильник гасят аудиосессию, и сама она обратно не включается: HaishinKit
        // возобновляет только свой захват, а сессию поднять некому — эфир продолжался бы молча.
        NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: AVAudioSession.sharedInstance(), queue: .main
        ) { [weak self] note in
            guard
                let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                AVAudioSession.InterruptionType(rawValue: raw) == .ended
            else { return }
            self?.reactivateAudioSession()
        }
        // Уходя в фон, HaishinKit снимает вход камеры с сессии, а на возврате добавляет заново —
        // по AVCaptureDevice.h это сбрасывает частоту к значению формата (30 вместо 24).
        // К didBecomeActive вход обычно уже на месте; если нет — сброс поймает FrameRateGuard.
        NotificationCenter.default.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            Task { await self?.applyCameraFrameRate() }
        }
    }

    // MARK: - Камера

    func cameras() -> [BridgeCamera] {
        CameraCatalog.all().map { BridgeCamera(id: $0.uniqueID, label: CameraCatalog.label(for: $0), isFront: $0.position == .front) }
    }

    func selectCamera(id: String, done: @escaping (String?) -> Void) {
        Task {
            guard let device = AVCaptureDevice(uniqueID: id) else {
                done("camera \(id) not found")
                return
            }
            do {
                try await mixer.attachVideo(device, track: 0) { unit in
                    // стабилизация по умолчанию включена, как и на Android; экран может выключить
                    unit.preferredVideoStabilizationMode = Self.lowLatencyStabilization(for: device)
                    // Зеркалить захват нельзя: HaishinKit раскатывает флаг на коннекты
                    // AVCaptureVideoDataOutput, а оттуда кадр идёт и в превью, и в кодер —
                    // зрители получали бы надписи задом наперёд. Зеркалим только превью.
                }
                currentCamera = device
                await mirrorPreview(device.position == .front)
                NSLog("[Camera] стабилизация: %@", Self.name(Self.lowLatencyStabilization(for: device)))
                // AVCaptureSession по умолчанию сама переписывает общую аудиосессию под себя
                // и теряет наши опции — в том числе mixWithOthers, из-за чего глохла бы
                // чужая музыка. Запрещаем один раз, до того как поднимем свою.
                try? await mixer.configuration { session in
                    session.automaticallyConfiguresApplicationAudioSession = false
                }
                try await mixer.setFrameRate(frameRate)
                await applyCameraFrameRate()
                await watchFrameRate(of: device)
                await applyOrientation()
                // Без этого MediaMixer не запускает сессию захвата: ни превью, ни кадров в эфир.
                // Повторный вызов безопасен — внутри выход по isRunning.
                await mixer.startRunning()
                done(nil)
            } catch {
                done(String(describing: error))
            }
        }
    }

    func previewView() -> UIView { preview }

    /// Показывать кадры на экране или нет. Выключенное превью перестаёт получать кадры —
    /// иначе выключение ради охлаждения почти ничего бы не экономило. Так же сделано
    /// в Moblin: подача кадров в превью стоит под явным условием (VideoUnit.swift:916).
    func setPreviewEnabled(enabled: Bool) {
        // Не снимаем с выходов микшера: слой нужен живым, иначе «картинка в картинке»
        // не поднимется и эфир в фоне оборвётся. Флаг останавливает саму передачу кадра
        // в слой — это и есть вся работа, которую выключение превью должно убирать.
        Task { @MainActor in preview.isFeeding = enabled }
    }

    /// Фронтальную камеру стример видит зеркальной — как в зеркале, иначе двигаться неудобно.
    /// В эфир при этом уходит незеркальный кадр, как на Android.
    @MainActor
    private func mirrorPreview(_ mirrored: Bool) {
        preview.setMirrored(mirrored)
    }

    func capabilities() -> BridgeCameraCapabilities {
        guard let device = currentCamera else {
            return BridgeCameraCapabilities(ready: false, minExposureBias: 0, maxExposureBias: 0, lowLightBoost: false, stabilization: false)
        }
        return BridgeCameraCapabilities(
            ready: true,
            minExposureBias: device.minExposureTargetBias,
            maxExposureBias: device.maxExposureTargetBias,
            lowLightBoost: device.isLowLightBoostSupported,
            stabilization: device.activeFormat.isVideoStabilizationModeSupported(.auto)
        )
    }

    func setExposureBias(ev: Float) {
        configureDevice { device in
            let bias = min(max(ev, device.minExposureTargetBias), device.maxExposureTargetBias)
            device.setExposureTargetBias(bias, completionHandler: nil)
        }
    }

    func setAeAwbLock(locked: Bool) {
        configureDevice { device in
            if locked {
                if device.isExposureModeSupported(.locked) { device.exposureMode = .locked }
                if device.isWhiteBalanceModeSupported(.locked) { device.whiteBalanceMode = .locked }
            } else {
                if device.isExposureModeSupported(.continuousAutoExposure) { device.exposureMode = .continuousAutoExposure }
                if device.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { device.whiteBalanceMode = .continuousAutoWhiteBalance }
            }
        }
    }

    func setLowLightBoost(enabled: Bool) {
        configureDevice { device in
            if device.isLowLightBoostSupported { device.automaticallyEnablesLowLightBoostWhenAvailable = enabled }
        }
    }

    func setStabilization(enabled: Bool) {
        Task {
            try? await mixer.configuration(video: 0) { unit in
                guard let device = unit.device else { return }
                unit.preferredVideoStabilizationMode = enabled ? Self.lowLatencyStabilization(for: device) : .off
            }
        }
    }

    /// Частота кадров самой камере, в обход `mixer.setFrameRate`.
    ///
    /// `MediaMixer.setFrameRate` доходит до устройства только в режиме `.passthrough`; с
    /// оверлеями микшер уходит в `.offscreen` и там меняет лишь частоту своего displayLink,
    /// а сенсор продолжает снимать на частоте формата — обычно 30 при наших 24. Лишние кадры
    /// проходят весь тракт и выбрасываются, грея телефон впустую. Способ показан в
    /// документации самого HaishinKit (MediaMixer.setFrameRate).
    ///
    /// Звать нужно и после смены пресета, и после возврата входа камеры в сессию: по заголовку
    /// AVCaptureDevice.h и то и другое сбрасывает `activeVideoMinFrameDuration` к значению формата.
    private func applyCameraFrameRate() async {
        guard currentCamera != nil else { return }
        let wanted = frameRate
        do {
            try await mixer.configuration(video: 0) { unit in
                // уже стоит — камеру зря не перенастраиваем
                if let device = unit.device, FrameRateGuard.holds(wanted, on: device) { return }
                // формат может не уметь нужную частоту — внутри тогда подбирается другой
                try unit.setFrameRate(wanted)
                guard let device = unit.device else { return }
                let actual = 1.0 / CMTimeGetSeconds(device.activeVideoMinFrameDuration)
                NSLog("[Camera] камера снимает %.0f к/с, в эфир %.0f", actual, wanted)
            }
        } catch {
            NSLog("[Camera] частота %.0f к/с не встала: %@", wanted, String(describing: error))
        }
    }

    @MainActor
    private func watchFrameRate(of device: AVCaptureDevice) {
        frameRateGuard = FrameRateGuard(
            device: device,
            wanted: { [weak self] in self?.frameRate },
            restore: { [weak self] in await self?.applyCameraFrameRate() }
        )
    }

    /// Стабилизация, которая не ломает эфир задержкой.
    ///
    /// `.auto` брать нельзя: система выбирает кинематографический режим, а он, по документации
    /// Apple, «вносит намного большую задержку в тракт захвата» и ест заметно больше памяти.
    /// На живом телефоне это видно глазом — картинка на экране отстаёт от происходящего.
    ///
    /// Берём самый дешёвый из доступных: сперва низколатентный (iOS 17+), затем стандартный.
    /// Если формат не умеет ни того, ни другого — лучше без стабилизации, чем со скрытым
    /// откатом в `.off`: неподдерживаемый режим система молча превращает именно в него.
    private static func lowLatencyStabilization(for device: AVCaptureDevice) -> AVCaptureVideoStabilizationMode {
        let format = device.activeFormat
        if #available(iOS 17.0, *), format.isVideoStabilizationModeSupported(.previewOptimized) {
            return .previewOptimized
        }
        if format.isVideoStabilizationModeSupported(.standard) {
            return .standard
        }
        return .off
    }

    private static func name(_ mode: AVCaptureVideoStabilizationMode) -> String {
        switch mode {
        case .off: return "выключена"
        case .standard: return "стандартная"
        case .cinematic: return "кинематографическая"
        case .cinematicExtended: return "расширенная кинематографическая"
        case .previewOptimized: return "низколатентная"
        case .auto: return "авто"
        @unknown default: return "неизвестная (\(mode.rawValue))"
        }
    }

    // MARK: - Эфир

    func configure(config: BridgeVideoConfig, done: @escaping (String?) -> Void) {
        videoSettings = VideoCodecSettings(
            videoSize: CGSize(width: Int(config.width), height: Int(config.height)),
            bitRate: Int(config.bitrateKbps) * 1000,
            profileLevel: config.hevc
                ? kVTProfileLevel_HEVC_Main_AutoLevel as String
                : kVTProfileLevel_H264_High_AutoLevel as String,
            maxKeyFrameIntervalDuration: config.keyFrameIntervalSec,
            expectedFrameRate: Double(config.fps),
            codec: config.hevc ? .hevc : .h264
        )
        audioSettings = AudioCodecSettings(bitRate: Int(config.audioBitrateKbps) * 1000)
        frameRate = Double(config.fps)
        let preset: AVCaptureSession.Preset = config.height >= 1080 ? .hd1920x1080 : .hd1280x720
        Task {
            // Пресет захвата по размеру кадра эфира: у HaishinKit по умолчанию 720p, и при
            // настройках 1080p камера отдавала бы 1280x720, а кодер растягивал их до 1920x1080.
            await mixer.setSessionPreset(preset)
            do {
                try await mixer.setFrameRate(frameRate)
                // после смены пресета частота камеры сбрасывается к значению формата
                await applyCameraFrameRate()
                if let stream = srtStream {
                    try await stream.setVideoSettings(videoSettings)
                    try await stream.setAudioSettings(audioSettings)
                }
                done(nil)
            } catch {
                done(String(describing: error))
            }
        }
    }

    func connect(target: BridgeTarget, done: @escaping (String?) -> Void) {
        Task {
            await closeAll()
            closingOnPurpose = false
            activateAudioSession()
            await attachMicrophone()
            await MainActor.run { self.startPictureInPicture() }
            // configure() проходит ещё при открытии экрана, а до выхода в эфир частоту мог сбросить
            // QR-сканер: он открывает ту же камеру второй сессией, и в эфир уходило 30 к/с вместо 24
            await applyCameraFrameRate()
            do {
                if target.rtmpUrl.isEmpty {
                    try await connectSrt(target)
                } else {
                    try await connectRtmp(target.rtmpUrl)
                }
                startWatching()
                done(nil)
            } catch {
                await closeAll()
                done(String(describing: error))
            }
        }
    }

    func disconnect(done: @escaping () -> Void) {
        Task {
            closingOnPurpose = true
            await closeAll()
            // эфира нет — держать приложение в фоне больше незачем
            await MainActor.run { self.stopPictureInPicture() }
            done()
        }
    }

    func setBitrate(kbps: Int32) {
        videoSettings.bitRate = Int(kbps) * 1000
        let settings = videoSettings
        Task {
            if let stream = srtStream { try? await stream.setVideoSettings(settings) }
            if let stream = rtmpStream { try? await stream.setVideoSettings(settings) }
        }
    }

    func stats() -> BridgeStats? { cachedStats }

    func setOverlay(image: UIImage?, left: Int32, top: Int32) {
        let cgImage = image?.cgImage
        let size = videoSettings.videoSize
        // картинка размером с нарисованное, а не с кадр: её место в кадре приходит отдельно
        let origin = CGPoint(x: CGFloat(left), y: CGFloat(top))
        let mixer = self.mixer
        let overlay = self.overlay
        Task {
            // Накладывать картинки умеет только режим offscreen (кадр собирается заново на GPU).
            // Включаем его, лишь пока оверлей есть: без оверлея камера идёт в кодер напрямую, как раньше
            let wanted: VideoMixerSettings.Mode = cgImage == nil ? .passthrough : .offscreen
            if await overlay.mode != wanted {
                await mixer.setVideoMixerSettings(VideoMixerSettings(mode: wanted))
                await overlay.setMode(wanted)
            }
            await overlay.show(cgImage, at: origin, frame: size, on: mixer)
        }
    }

    func startCellularWake(host: String, port: Int32) {
        stopCellularWake()
        guard let nwPort = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return }
        // Обязательный сотовый интерфейс: ради такого соединения iOS поднимает сотовые данные
        // даже при Wi-Fi, и у pdp_ip0 появляется адрес — его подхватит IO бондинга (IP_BOUND_IF).
        // Само соединение ничего не шлёт: srtla_rec получает пакеты только от каналов бондинга.
        let params = NWParameters.udp
        params.requiredInterfaceType = .cellular
        let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: params)
        connection.stateUpdateHandler = { state in
            NSLog("[CellularWake] %@", String(describing: state))
        }
        connection.start(queue: .global(qos: .utility))
        cellularWake = connection
    }

    func stopCellularWake() {
        cellularWake?.cancel()
        cellularWake = nil
    }

    func setOnDisconnected(listener: @escaping (String?) -> Void) {
        onDisconnected = listener
    }

    // MARK: - Внутреннее

    /// Аудиосессия эфира. Поднимаем на переднем плане и больше не выключаем: из фона запись
    /// не завести, можно только продолжать уже начатую.
    ///
    /// Категория без режима — намеренно. `.voiceChat` включает обработку голоса (эхоподавление
    /// и автоусиление), и слушатели получают приглушённый, «телефонный» звук; `.videoRecording`
    /// сужает выбор микрофона. Так же сделано в Moblin (ModelAudio.swift).
    ///
    /// `setPrefersNoInterruptionsFromSystemAlerts` — чтобы будильник или звонок не обрывали эфир.
    private func activateAudioSession() {
        guard !audioSessionActive else { return }
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(
                .playAndRecord,
                // не глушим чужую музыку и пускаем звук в гарнитуру и динамик
                options: [.mixWithOthers, .allowBluetooth, .defaultToSpeaker]
            )
            try session.setPreferredSampleRate(48000)
            try session.setPrefersNoInterruptionsFromSystemAlerts(true)
            try session.setActive(true)
            audioSessionActive = true
        } catch {
            NSLog("[AudioSession] не поднялась: %@", String(describing: error))
        }
    }

    /// «Картинка в картинке» на слое превью. Сама по себе она нам не нужна — нужен её побочный
    /// эффект: пока PiP готова к показу, iOS не замораживает приложение в фоне, и эфир
    /// продолжается. Видео при этом всё равно замирает последним кадром (камера в фоне
    /// запрещена всем), но звук и соединение живут, и возвращаться к эфиру не надо.
    ///
    /// Делегат — обязательные заглушки: PiP думает, что проигрывает бесконечный живой поток.
    private func startPictureInPicture() {
        guard AVPictureInPictureController.isPictureInPictureSupported(), pipController == nil else { return }
        let source = AVPictureInPictureController.ContentSource(
            sampleBufferDisplayLayer: preview.layer,
            playbackDelegate: self
        )
        let controller = AVPictureInPictureController(contentSource: source)
        // окно PiP поднимается само, когда приложение уходит с экрана
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        pipController = controller
    }

    private func stopPictureInPicture() {
        pipController?.contentSource = nil
        pipController = nil
    }

    /// Микрофон нужен только в эфире.
    ///
    /// До эфира звук отдавать некому: превью его не берёт, а захват всё равно крутил бы
    /// кольцевой буфер и пересчёт формата несколько десятков раз в секунду — зря греющая
    /// работа всё время, пока открыт экран эфира.
    private func attachMicrophone() async {
        guard !microphoneAttached else { return }
        do {
            try await mixer.attachAudio(AVCaptureDevice.default(for: .audio))
            microphoneAttached = true
        } catch {
            NSLog("[Audio] микрофон не подключился: %@", String(describing: error))
        }
    }

    private func detachMicrophone() async {
        guard microphoneAttached else { return }
        try? await mixer.attachAudio(nil)
        microphoneAttached = false
    }

    /// Поднять сессию после прерывания. Категорию задаём заново: `AVCaptureSession` при
    /// перенастройке захвата подменяет её своей и теряет наши опции (`mixWithOthers` и прочие).
    private func reactivateAudioSession() {
        guard audioSessionActive else { return }
        audioSessionActive = false
        activateAudioSession()
    }

    private func connectSrt(_ target: BridgeTarget) async throws {
        // Запрос собираем строкой, а не URLQueryItem: тот экранирует «=» и «#» в streamid
        // (#!::r=live/имя,m=publish → %23!::r%3Dlive/имя,m%3Dpublish), а HaishinKit режет
        // absoluteString по «?» и «=» без раскодирования — SRS получал имя «имя,m%3Dpublish».
        var query = "streamid=\(target.streamId)"
        // SRTO_LATENCY у libsrt — в миллисекундах, как и в настройках
        query += "&latency=\(target.latencyMs)"
        if !target.passphrase.isEmpty {
            query += "&passphrase=\(target.passphrase)"
        }
        guard let url = URL(string: "srt://\(target.host):\(target.port)?\(query)") else {
            throw BridgeError.badSrtUrl
        }

        let connection = SRTConnection()
        let stream = SRTStream(connection: connection)
        try await stream.setVideoSettings(videoSettings)
        try await stream.setAudioSettings(audioSettings)
        await mixer.addOutput(stream)
        srtConnection = connection
        srtStream = stream
        try await connection.connect(url)
        await stream.publish()
    }

    private func connectRtmp(_ url: String) async throws {
        // rtmp://live.twitch.tv/app/<ключ>: последний сегмент — имя потока, остальное — адрес
        guard let slash = url.lastIndex(of: "/") else { throw BridgeError.badRtmpUrl }
        let base = String(url[..<slash])
        let name = String(url[url.index(after: slash)...])
        let connection = RTMPConnection()
        let stream = RTMPStream(connection: connection)
        try await stream.setVideoSettings(videoSettings)
        try await stream.setAudioSettings(audioSettings)
        await mixer.addOutput(stream)
        rtmpConnection = connection
        rtmpStream = stream
        _ = try await connection.connect(base)
        _ = try await stream.publish(name)
    }

    /// Снимок статистики для Kotlin и проверка, что соединение живо.
    ///
    /// Пять раз в секунду: HaishinKit обновляет счётчики раз в секунду своим таймером, а опрос
    /// чаще лишь сокращает задержку, с которой свежее значение попадёт в автобитрейт (до 200 мс
    /// вместо 500). Сами данные от этого не свежее — читается тот же кэш.
    private func startWatching() {
        watcher?.cancel()
        watcher = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 200_000_000)
                guard let self else { return }
                let alive: Bool
                if let connection = srtConnection {
                    alive = await connection.connected
                    if let data = await connection.performanceData {
                        cachedStats = BridgeStats(
                            sendRateKbps: Int32(data.mbpsSendRate * 1000),
                            rttMs: Int32(data.msRTT),
                            pktLossTotal: data.pktSndLossTotal,
                            pktRetransTotal: data.pktRetransTotal,
                            pktDropTotal: data.pktSndDropTotal,
                            sndBufferMs: data.msSndBuf,
                            bandwidthKbps: Int32(data.mbpsBandwidth * 1000),
                            // отправлено без повторов минус то, что ещё в пути
                            deliveredBytesTotal: Int64(data.byteSentTotal) - Int64(data.byteRetransTotal)
                                - Int64(data.pktFlightSize) * 1360,
                            // по подтверждениям общий код замечает, что сервер закрыл соединение,
                            // а телефон об этом так и не узнал
                            acksTotal: KotlinInt(int: data.pktRecvACKTotal)
                        )
                    }
                } else if let connection = rtmpConnection {
                    alive = await connection.connected
                } else {
                    return
                }
                if !alive {
                    if !closingOnPurpose { onDisconnected?("connection closed") }
                    return
                }
            }
        }
    }

    private func closeAll() async {
        watcher?.cancel()
        watcher = nil
        cachedStats = nil
        // эфира нет — микрофон можно отпустить, слушать его некому
        await detachMicrophone()
        if let stream = srtStream {
            await mixer.removeOutput(stream)
            _ = try? await stream.close()
        }
        if let connection = srtConnection { await connection.close() }
        if let stream = rtmpStream {
            await mixer.removeOutput(stream)
            _ = try? await stream.close()
        }
        if let connection = rtmpConnection { try? await connection.close() }
        srtStream = nil
        srtConnection = nil
        rtmpStream = nil
        rtmpConnection = nil
    }

    /// Куда класть кадр.
    ///
    /// Нельзя доверять одному `UIDevice.orientation`: лёжа на столе, в подвесе и в портрете он
    /// отдаёт `faceUp`/`portrait`/`unknown`, хотя экран эфира залочен в ландшафт и интерфейс
    /// на деле всегда в одном из двух горизонтальных положений. Раньше такие положения просто
    /// пропускались, и кадр оставался в прежнем — а на холодном старте ориентация ещё `unknown`,
    /// и кадр жёстко клался вправо: если интерфейс поднялся влево, он был перевёрнут сразу и
    /// сам не чинился, пока телефон физически не наклонят. Для съёмки со штатива это и есть
    /// «кадр не поворачивается».
    ///
    /// Поэтому при неизвестном положении берём ориентацию интерфейса — как в Moblin (UiUtils.swift).
    @MainActor
    private func captureOrientation() -> AVCaptureVideoOrientation {
        // Только горизонтальные положения: эфир всегда горизонтальный, и вертикально держать
        // телефон — не повод класть кадр на бок. `isValidInterfaceOrientation` сюда не годится,
        // он считает портрет допустимым, и кадр вставал вертикально.
        switch UIDevice.current.orientation {
        case .landscapeLeft, .landscapeRight:
            if let known = DeviceUtil.videoOrientation(by: UIDevice.current.orientation) { return known }
        default:
            break
        }
        // Телефон вертикально, плашмя или ориентация ещё неизвестна — берём ту горизонталь,
        // в которой стоит экран: он залочен в ландшафт, так что всегда отвечает осмысленно.
        let interface = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.session.role == .windowApplication }?
            .interfaceOrientation
        switch interface {
        case .landscapeLeft: return .landscapeLeft
        case .landscapeRight: return .landscapeRight
        default: return appliedOrientation ?? .landscapeRight
        }
    }

    /// Эфир всегда горизонтальный: экран залочен в ландшафт, кадр следует за интерфейсом.
    @MainActor
    private func applyOrientation() async {
        let orientation = captureOrientation()
        guard orientation != appliedOrientation else { return }
        appliedOrientation = orientation
        await mixer.setVideoOrientation(orientation)
        // видно ли, что поворот реально доехал до коннектов захвата
        try? await mixer.configuration(video: 0) { unit in
            let supported = unit.output?.connections.map { $0.isVideoOrientationSupported } ?? []
            let applied = unit.output?.connections.map { $0.videoOrientation.rawValue } ?? []
            NSLog("[Orient] устройство=%ld просим=%ld поддержка=%@ стало=%@",
                  UIDevice.current.orientation.rawValue, orientation.rawValue,
                  String(describing: supported), String(describing: applied))
        }
    }

    private func configureDevice(_ change: @escaping @Sendable (AVCaptureDevice) -> Void) {
        Task {
            try? await mixer.configuration(video: 0) { unit in
                guard let device = unit.device else { return }
                try device.lockForConfiguration()
                change(device)
                device.unlockForConfiguration()
            }
        }
    }

    private enum BridgeError: Error {
        case badRtmpUrl
        case badSrtUrl
    }
}

/// Возвращает камере частоту эфира, если её сбросила система.
///
/// Сбрасывает она молча: при смене формата, пресета и добавлении входа в сессию, в том числе в чужую
/// (QR-сканер открывает ту же камеру). Без присмотра
/// камера снимала бы 30 к/с при 24 в настройках до следующего переподключения.
@MainActor
private final class FrameRateGuard {
    private static let maxAttempts = 5
    /// Продержалась столько — следующий сброс считаем новым, а не продолжением борьбы.
    private static let calmSeconds: TimeInterval = 10

    private let device: AVCaptureDevice
    private let wanted: () -> Double?
    private let restore: () async -> Void
    private var observations: [NSKeyValueObservation] = []
    private var check: Task<Void, Never>?
    private var attempts = 0
    private var lastAttempt = Date.distantPast

    init(device: AVCaptureDevice, wanted: @escaping () -> Double?, restore: @escaping () async -> Void) {
        self.device = device
        self.wanted = wanted
        self.restore = restore
        let changed: @Sendable () -> Void = { [weak self] in
            Task { @MainActor in self?.scheduleCheck() }
        }
        observations = [
            device.observe(\.activeVideoMinFrameDuration) { _, _ in changed() },
            device.observe(\.activeVideoMaxFrameDuration) { _, _ in changed() },
        ]
    }

    /// Обе границы на нужной частоте: по одной минимальной камера в темноте ушла бы ниже.
    nonisolated static func holds(_ frameRate: Double, on device: AVCaptureDevice) -> Bool {
        [device.activeVideoMinFrameDuration, device.activeVideoMaxFrameDuration].allSatisfy {
            $0.isNumeric && abs(CMTimeGetSeconds($0) * frameRate - 1) < 0.01
        }
    }

    /// Границы меняются по одной, и свои же правки тоже приходят сюда — ждём, пока улягутся.
    private func scheduleCheck() {
        guard check == nil else { return }
        check = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 100_000_000)
            await self?.restoreIfNeeded()
        }
    }

    private func restoreIfNeeded() async {
        check = nil
        guard let frameRate = wanted(), !Self.holds(frameRate, on: device) else { return }
        if Date().timeIntervalSince(lastAttempt) > Self.calmSeconds { attempts = 0 }
        guard attempts < Self.maxAttempts else { return }
        attempts += 1
        lastAttempt = Date()
        NSLog("[Camera] система сбросила частоту, возвращаем %.0f к/с (попытка %ld)", frameRate, attempts)
        await restore()
    }
}

/// Картинка оверлеев на экране микшера. Экран HaishinKit живёт на своём глобальном акторе.
@ScreenActor
private final class OverlayLayer {
    private(set) var mode: VideoMixerSettings.Mode = .passthrough
    private var object: ImageScreenObject?

    /// Создаётся мостом вне ScreenActor; полей с состоянием при создании не трогает.
    nonisolated init() {}

    func setMode(_ mode: VideoMixerSettings.Mode) {
        self.mode = mode
    }

    /// Слой размером с картинку и на своём месте в кадре [frame]: композиция на каждом кадре идёт
    /// по площади бейджа, а не всего 1080p. Оверлеи нарисованы в пикселях кадра эфира, как на Android.
    func show(_ image: CGImage?, at origin: CGPoint, frame: CGSize, on mixer: MediaMixer) {
        if mixer.screen.size != frame { mixer.screen.size = frame }
        guard let image else {
            object?.isVisible = false
            return
        }
        let target: ImageScreenObject
        if let object {
            target = object
        } else {
            target = ImageScreenObject()
            target.horizontalAlignment = .left
            target.verticalAlignment = .top
            // камера — первый ребёнок экрана, добавленный позже рисуется поверх
            try? mixer.screen.addChild(target)
            object = target
        }
        // выравнивание слева сверху, так что место в кадре задаётся отступом от этого угла
        target.layoutMargin = .init(top: origin.y, left: origin.x, bottom: 0, right: 0)
        target.size = CGSize(width: image.width, height: image.height)
        target.isVisible = true
        target.ciImage = CIImage(cgImage: image)
        // смена отступа сама по себе разметку устаревшей не помечает — переехавший слой застрял бы
        target.invalidateLayout()
    }
}

/// Камеры телефона: фронтальная и тыловые объективы по отдельности, как на Android.
private enum CameraCatalog {

    static func all() -> [AVCaptureDevice] {
        AVCaptureDevice.DiscoverySession(
            deviceTypes: [.builtInWideAngleCamera, .builtInUltraWideCamera, .builtInTelephotoCamera],
            mediaType: .video,
            position: .unspecified
        ).devices
            // тыловые — первыми: основная камера стрима
            .sorted { lhs, rhs in (lhs.position == .back ? 0 : 1) < (rhs.position == .back ? 0 : 1) }
    }

    static func label(for device: AVCaptureDevice) -> String {
        let russian = Locale.preferredLanguages.first?.hasPrefix("ru") == true
        if device.position == .front { return russian ? "Фронт" : "Front" }
        switch device.deviceType {
        case .builtInUltraWideCamera: return russian ? "Ультра" : "Ultra"
        case .builtInTelephotoCamera: return russian ? "Теле" : "Tele"
        default: return russian ? "Осн" : "Main"
        }
    }
}

/// Заглушки для «картинки в картинке»: она показывает живой эфир, а не запись, поэтому
/// перемотки нет, пауз нет, диапазон времени бесконечный.
extension HaishinMediaBridge: AVPictureInPictureSampleBufferPlaybackDelegate {

    func pictureInPictureController(_: AVPictureInPictureController, setPlaying _: Bool) {}

    func pictureInPictureControllerTimeRangeForPlayback(_: AVPictureInPictureController) -> CMTimeRange {
        CMTimeRange(start: .negativeInfinity, duration: .positiveInfinity)
    }

    func pictureInPictureControllerIsPlaybackPaused(_: AVPictureInPictureController) -> Bool { false }

    func pictureInPictureController(_: AVPictureInPictureController, didTransitionToRenderSize _: CMVideoDimensions) {}

    func pictureInPictureController(
        _: AVPictureInPictureController,
        skipByInterval _: CMTime,
        completion completionHandler: @escaping () -> Void
    ) {
        completionHandler()
    }
}
