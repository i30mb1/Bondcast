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
final class HaishinMediaBridge: NSObject, MediaBridge, BridgeVoiceFirst, BridgeLiveResize {

    private let mixer = MediaMixer()
    /// Один вид и на экран, и как источник «картинки в картинке»: второй приёмник кадров
    /// обошёлся бы лишним полнокадровым проходом 24 раза в секунду.
    private let preview = PreviewView(frame: .zero)
    /// Живёт, пока идёт эфир: держит приложение выполняющимся в фоне.
    private var pipController: AVPictureInPictureController?

    @Locked private var srtConnection: SRTConnection?
    @Locked private var srtStream: SRTStream?
    @Locked private var rtmpConnection: RTMPConnection?
    @Locked private var rtmpStream: RTMPStream?
    /// Между микшером и эфиром SRT; у прямого RTMP его нет, как и «голоса вперёд».
    @Locked private var frameGate: FrameGate?

    private let encoderSettings = EncoderSettings()
    private lazy var liveResize = LiveResize(
        settings: encoderSettings,
        passedPictures: { [weak self] in self?.frameGate?.passedPictures ?? 0 },
        apply: { [weak self] in try await self?.applyEncoderSettings() }
    )
    @Locked private var frameRate: Double = 30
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
    @Locked private var cachedStats: BridgeStats?
    private var watcher: Task<Void, Never>?
    private var onDisconnected: ((String?) -> Void)?
    /// Отключение по просьбе контроллера — не обрыв, сообщать о нём не надо.
    private var closingOnPurpose = false
    /// Соединение через сотовую — держит сотовые данные включёнными, пока идёт бондинг.
    private var cellularWake: NWConnection?
    private let overlay = OverlayOutput()
    private let cameraParking = CameraParking()
    private let turns = StreamTurns()
    /// Свёрнуты ли мы и нужна ли в фоне камера. Меняются сразу, а исполняет их [syncCamera], когда бы ни дошла очередь:
    /// приложение могло заснуть с невыполненным «отпустить», и на возврате оно убрало бы уже нужную камеру.
    @Locked private var isInBackground = false
    @Locked private var isCameraReleased = false

    override init() {
        super.init()
        InBandCodecFactory.shared.onFirstKey { [liveResize] in liveResize.onFirstKey($0) }
        InBandCodecFactory.shared.onEncoding { [weak self] in self?.frameGate?.onEncoding(at: $0) }
        Task { @MainActor in
            // Без этого UIDevice.orientation всегда .unknown, а уведомление о повороте не приходит:
            // кадр так и остался бы в той ориентации, что выставлена при запуске.
            UIDevice.current.beginGeneratingDeviceOrientationNotifications()
            // первым: и превью, и эфир получают кадр уже с оверлеями
            await self.mixer.addOutput(self.overlay)
            await self.mixer.addOutput(self.preview)
            await self.applyOrientation()
        }
        NotificationCenter.default.addObserver(
            forName: UIDevice.orientationDidChangeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            Task { await self?.applyOrientation() }
        }
        for (name, inBackground) in [
            (UIApplication.didEnterBackgroundNotification, true),
            (UIApplication.willEnterForegroundNotification, false),
        ] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                guard let self else { return }
                isInBackground = inBackground
                // окошко запрещено в настройках iOS — камеру вот-вот отберут
                isCameraReleased = inBackground && pipController?.isPictureInPictureActive != true
                Task { await self.syncCamera() }
            }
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
            Task { @MainActor in self?.returnPreviewFromWindow() }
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
                cameraParking.forget()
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
                    // Камера и в свёрнутом приложении, пока видно окошко «картинки в картинке». Включать можно
                    // только до запуска сессии; HaishinKit при этом сам перестаёт снимать камеру в фоне.
                    if session.isMultitaskingCameraAccessSupported { session.isMultitaskingCameraAccessEnabled = true }
                    NSLog("[Camera] камера в фоне: %@", session.isMultitaskingCameraAccessEnabled ? "да" : "нет")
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

    /// Успеть до системы: отобрав камеру сама, она остановит и звук, а начать запись заново из фона iOS не даёт.
    /// Без эфира беречь нечего — камера остаётся в сессии, и система вернёт её сама.
    private func syncCamera() async {
        var stopped: AVCaptureSession?
        var isReturned = false
        await mixer.configuration { session in
            if isCameraReleased, microphoneAttached {
                cameraParking.park(session)
                NSLog("[Camera] свёрнуты без окошка: камера отпущена, звук идёт дальше")
            } else if !isCameraReleased, cameraParking.isParked {
                cameraParking.restore(session)
                isReturned = true
                if !session.isRunning { stopped = session }
            }
        }
        stopped?.startRunning()
        if isReturned { await applyCameraFrameRate() }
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
    /// Иначе сенсор снимает на частоте формата — обычно 30 при наших 24, и лишние кадры проходят
    /// весь тракт и выбрасываются, грея телефон впустую. Способ показан в документации самого
    /// HaishinKit (MediaMixer.setFrameRate).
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
        let video = VideoCodecSettings(
            videoSize: CGSize(width: Int(config.width), height: Int(config.height)),
            bitRate: Int(config.bitrateKbps) * 1000,
            profileLevel: config.hevc
                ? kVTProfileLevel_HEVC_Main_AutoLevel as String
                : kVTProfileLevel_H264_High_AutoLevel as String,
            maxKeyFrameIntervalDuration: config.keyFrameIntervalSec,
            expectedFrameRate: Double(config.fps),
            codec: config.hevc ? .hevc : .h264
        )
        encoderSettings.configure(video: video, audioBitRate: Int(config.audioBitrateKbps) * 1000)
        liveResize.reset()
        frameGate?.setStill(false)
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
                try await applyEncoderSettings()
                done(nil)
            } catch {
                done(String(describing: error))
            }
        }
    }

    func connect(target: BridgeTarget, done: @escaping (String?) -> Void) {
        turns.next { [self] isCurrent in
            await closeAll()
            // передумали, пока закрывался прошлый эфир: микрофон и окошко уже не поднимаем
            guard isCurrent() else { return done("отменено") }
            closingOnPurpose = false
            encoderSettings.restart()
            activateAudioSession()
            await attachMicrophone()
            await MainActor.run { self.startPictureInPicture() }
            // configure() проходит ещё при открытии экрана, а до выхода в эфир частоту мог сбросить
            // QR-сканер: он открывает ту же камеру второй сессией, и в эфир уходило 30 к/с вместо 24
            await applyCameraFrameRate()
            do {
                if target.rtmpUrl.isEmpty {
                    try await connectSrt(target, isCurrent)
                } else {
                    try await connectRtmp(target.rtmpUrl, isCurrent)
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
        let closing = turns.next { [self] _ in
            closingOnPurpose = true
            await closeAll()
            // эфира нет — держать приложение в фоне больше незачем
            await MainActor.run { self.stopPictureInPicture() }
        }
        Task {
            // прошлое подключение могло ещё не ответить; оно не выйдет в эфир, и кнопке ждать его незачем
            _ = await closing.finishes(within: 2)
            done()
        }
    }

    func setBitrate(kbps: Int32) {
        encoderSettings.setVideoBitRate(Int(kbps) * 1000)
        Task { try? await applyEncoderSettings() }
    }

    // MARK: - Слабая сеть
    // Только на своём сервере, как и на Android: прямой RTMP под сеть не подстраивается.

    func setAudioBitrate(kbps: Int32) {
        guard srtStream != nil else { return }
        let taken = encoderSettings.setAudioBitRate(Int(kbps) * 1000)
        NSLog("[Audio] звук %ld кбит/с, просили %d", taken / 1000, kbps)
        Task { try? await applyEncoderSettings() }
    }

    func audioBitrateKbps() -> Int32 { Int32(encoderSettings.audioBitRate / 1000) }

    func setStillPicture(still: Bool) {
        guard let frameGate else { return }
        NSLog("[Video] картинка %@", still ? "стоит" : "живая")
        encoderSettings.setStill(still)
        frameGate.setStill(still)
        Task { try? await applyEncoderSettings() }
    }

    func resizeVideo(width: Int32, height: Int32, done: @escaping (KotlinBoolean) -> Void) {
        guard srtStream != nil else {
            done(KotlinBoolean(bool: false))
            return
        }
        liveResize.resize(to: CGSize(width: Int(width), height: Int(height))) { done(KotlinBoolean(bool: $0)) }
    }

    func stats() -> BridgeStats? { cachedStats }

    func setOverlay(image: UIImage?, left: Int32, top: Int32, frameWidth: Int32, frameHeight: Int32) {
        overlay.stamp.show(
            image?.cgImage,
            at: CGPoint(x: CGFloat(left), y: CGFloat(top)),
            frame: CGSize(width: Int(frameWidth), height: Int(frameHeight))
        )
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

    /// «Картинка в картинке» на слое превью. Пока она есть, iOS не замораживает приложение в фоне и не отбирает
    /// камеру (`isMultitaskingCameraAccessEnabled`): свернул — эфир идёт дальше, а стример видит его в окошке.
    /// Окошко закрыли крестиком — камера останавливается, звук и соединение живут.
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
        controller.delegate = self
        pipController = controller
    }

    /// Окошко само не закрывается, когда приложение открывают с иконки: картинка оставалась бы в нём, а на месте
    /// превью стояла заглушка системы.
    @MainActor
    private func returnPreviewFromWindow() {
        guard let pipController, pipController.isPictureInPictureActive else { return }
        pipController.stopPictureInPicture()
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

    private func connectSrt(_ target: BridgeTarget, _ isCurrent: () -> Bool) async throws {
        // Имя потока и пароль — прямо в сокет, а не в адрес: HaishinKit режет его по «?» и «&» и не раскодирует
        // проценты. Пароль с пробелом, «&», «#» или кириллицей уходил на сервер другим.
        guard let url = URL(string: "srt://\(target.host):\(target.port)") else {
            throw BridgeError.badSrtUrl
        }

        let connection = SRTConnection()
        // SRTO_LATENCY у libsrt — в миллисекундах, как и в настройках
        try await connection.setSocketOption(SRTSocketOption(name: .latency, value: String(target.latencyMs)))
        try await connection.setSocketOption(SRTSocketOption(name: .streamid, value: target.streamId))
        if !target.passphrase.isEmpty {
            try await connection.setSocketOption(SRTSocketOption(name: .passphrase, value: target.passphrase))
        }
        let stream = SRTStream(connection: connection)
        let gate = FrameGate(stream) { [weak self] in self?.onSoundFormat($0) }
        try await InBandCodecFactory.register()
        InBandCodecFactory.shared.forgetPrevious()
        try await encoderSettings.apply(to: stream, codecFactory: InBandCodecFactory.shared.identifier)
        await mixer.addOutput(gate)
        srtConnection = connection
        srtStream = stream
        frameGate = gate
        try await connection.connect(url)
        let hasPicture = await gate.hasLivePicture()
        guard isCurrent() else { throw BridgeError.cancelled }
        // звук publish() добавит сам, если он уже идёт, а видео впереди него придержит FrameGate
        await stream.setExpectedMedias([.video])
        gate.holdUntilSound()
        await stream.publish()
        startSoundAnyway(stream, gate, hasPicture: hasPicture)
    }

    /// Картинки нет: переподключились свёрнутыми и камера молчит, или кодер занят записью экрана. Голос зрителю нужен
    /// сразу, а не когда она появится.
    ///
    /// Заглушка уходит вместе с первым звуком: во время звонка нет и его, а раньше времени она сама развела бы дорожки.
    private func startSoundAnyway(_ stream: SRTStream, _ gate: FrameGate, hasPicture: Bool) {
        Task {
            while !gate.hasSound {
                try? await Task.sleep(nanoseconds: 10_000_000)
                // эфир закрыли или камера успела раньше
                guard frameGate === gate, hasPicture || gate.passedPictures == 0 else { return }
            }
            if hasPicture {
                // обычно первый кадр готов за десятки миллисекунд
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard frameGate === gate, !InBandCodecFactory.shared.hasPicture else { return }
            }
            NSLog("[Video] картинки нет, эфир начинается со звука")
            // publish() мог добавить к ожидаемым и звук — тогда упаковщик выбросил бы заглушку, не дождавшись его формата
            await stream.setExpectedMedias([.video])
            let now = CMClockGetTime(CMClockGetHostTimeClock())
            guard
                let codec = encoderSettings.videoCodec,
                let placeholder = InBandCodecFactory.placeholder(codec, at: now)
            else { return }
            await stream.append(placeholder)
        }
    }

    /// Отдать последние настройки кодеров идущему эфиру.
    private func applyEncoderSettings() async throws {
        if let stream = srtStream {
            try await encoderSettings.apply(to: stream, codecFactory: InBandCodecFactory.shared.identifier)
        }
        if let stream = rtmpStream {
            try await encoderSettings.apply(to: stream, codecFactory: VideoToolboxCodecFactory().identifier)
        }
    }

    private func onSoundFormat(_ format: AVAudioFormat) {
        let rate = encoderSettings.onSoundFormat(format)
        NSLog("[Audio] микрофон %.0f Гц, каналов %u: звук %ld кбит/с", format.sampleRate, format.channelCount, rate.taken / 1000)
        // обычно кодер берёт, что просили, и трогать его незачем: смена битрейта — провал звука на 20 мс
        guard rate.taken != rate.wanted else { return }
        Task { try? await applyEncoderSettings() }
    }

    private func connectRtmp(_ url: String, _ isCurrent: () -> Bool) async throws {
        // rtmp://live.twitch.tv/app/<ключ>: последний сегмент — имя потока, остальное — адрес
        guard let slash = url.lastIndex(of: "/") else { throw BridgeError.badRtmpUrl }
        let base = String(url[..<slash])
        let name = String(url[url.index(after: slash)...])
        let connection = RTMPConnection()
        let stream = RTMPStream(connection: connection)
        try await encoderSettings.apply(to: stream, codecFactory: VideoToolboxCodecFactory().identifier)
        await mixer.addOutput(stream)
        rtmpConnection = connection
        rtmpStream = stream
        _ = try await connection.connect(base)
        guard isCurrent() else { throw BridgeError.cancelled }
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
                    // ключевого кадра уже не будет, а смену размера общий код ждёт
                    liveResize.reset()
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
        liveResize.reset()
        // эфира нет — микрофон можно отпустить, слушать его некому
        await detachMicrophone()
        if let gate = frameGate { await mixer.removeOutput(gate) }
        let (stream, connection) = (srtStream, srtConnection)
        let closing = Task {
            if let stream { _ = try? await stream.close() }
            if let connection { await connection.close() }
        }
        // Поток может стоять в очереди за кодером, который не отвечает. Кнопка «Завершить» ждать его не должна:
        // он закроется сам, как только кодер отпустит
        if await !closing.finishes(within: 2) { NSLog("[Stream] поток не закрылся за 2 с, закроется сам") }
        if let stream = rtmpStream {
            await mixer.removeOutput(stream)
            _ = try? await stream.close()
        }
        if let connection = rtmpConnection { try? await connection.close() }
        frameGate = nil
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
        case cancelled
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

/// Стоит у микшера первым и впечатывает оверлеи в кадр, пока его не получили превью и эфир.
private final class OverlayOutput: MediaMixerOutput, @unchecked Sendable {
    let videoTrackId: UInt8? = UInt8.max
    let audioTrackId: UInt8? = nil
    let stamp = OverlayStamp()
    private var isRefusalLogged = false

    func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {}

    func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {}

    func mixer(_ mixer: MediaMixer, didOutput sampleBuffer: CMSampleBuffer) {
        guard let pixels = sampleBuffer.imageBuffer, !stamp.apply(to: pixels), !isRefusalLogged else { return }
        isRefusalLogged = true
        NSLog("[Overlay] формат кадра %u не поддержан, оверлеев в эфире нет", CVPixelBufferGetPixelFormatType(pixels))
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
        if device.position == .front {
            // на iPad спереди бывает две камеры: с одинаковой подписью их не различить
            guard device.deviceType == .builtInUltraWideCamera else { return russian ? "Фронт" : "Front" }
            return russian ? "Фронт шир." : "Front wide"
        }
        switch device.deviceType {
        case .builtInUltraWideCamera: return russian ? "Ультра" : "Ultra"
        case .builtInTelephotoCamera: return russian ? "Теле" : "Tele"
        default: return russian ? "Осн" : "Main"
        }
    }
}

extension HaishinMediaBridge: AVPictureInPictureControllerDelegate {
    /// Свернули очень быстро: окошко открылось уже после того, как камеру отпустили.
    func pictureInPictureControllerDidStartPictureInPicture(_: AVPictureInPictureController) {
        guard isCameraReleased else { return }
        isCameraReleased = false
        Task { await syncCamera() }
    }

    /// Окошко закрывают крестиком: камеру система отберёт примерно через секунду.
    func pictureInPictureControllerWillStopPictureInPicture(_: AVPictureInPictureController) {
        guard isInBackground else { return }
        isCameraReleased = true
        Task { await syncCamera() }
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
