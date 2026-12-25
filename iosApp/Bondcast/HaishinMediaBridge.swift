import AVFoundation
import AVKit
import CoreImage
import HaishinKit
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
final class HaishinMediaBridge: NSObject, MediaBridge, BridgeVoiceFirst, BridgeLiveResize, BridgeSecondCamera {

    /// Две камеры умеет только сеанс, созданный для двух, поэтому с тумблером «Вторая камера» микшер меняется целиком — см. [replaceMixer].
    @Locked private var mixer = MediaMixer()
    /// Нынешний микшер — для двух камер.
    @Locked private var isPairMixer = false
    /// Один вид и на экран, и как источник «картинки в картинке»: второй приёмник кадров
    /// обошёлся бы лишним полнокадровым проходом 24 раза в секунду.
    private let preview = PreviewView(frame: .zero)
    /// Живёт, пока идёт эфир: держит приложение выполняющимся в фоне.
    private var pipController: AVPictureInPictureController?
    /// Эфир идёт или восстанавливается после обрыва, см. [setWindowWanted].
    @Locked private var isWindowWanted = false

    @Locked private var srtConnection: SRTConnection?
    @Locked private var srtStream: SRTStream?
    @Locked private var rtmpConnection: RTMPConnection?
    @Locked private var rtmpStream: RTMPStream?
    /// Между микшером и эфиром SRT; у прямого RTMP его нет, как и «голоса вперёд».
    @Locked private var frameGate: FrameGate?
    /// Первый приёмник эфира у микшера: и SRT, и RTMP получают кадры через него.
    @Locked private var airInput: ForwardOnlyOutput?

    private let encoderSettings = EncoderSettings()
    private lazy var liveResize = LiveResize(
        settings: encoderSettings,
        passedPictures: { [weak self] in self?.frameGate?.passedPictures ?? 0 },
        apply: { [weak self] in try await self?.applyEncoderSettings() }
    )
    @Locked private var frameRate: Double = 30
    /// Размер кадра камеры: 1080p или 720p, по кадру эфира.
    @Locked private var captureSize = CGSize(width: 1280, height: 720)
    @Locked private var currentCamera: AVCaptureDevice?
    /// С чем открыта нынешняя пара: поменялось — формат обеим камерам ставят заново.
    private var openedLook: CaptureLook?
    /// Камеру открыли, а съёмка не началась: приложение в этот миг сворачивали.
    @Locked private var isStartPending = false

    @Locked private var inset: InsetCamera?
    private let insetPicture: InsetPicture
    @Locked private var isInsetShown = false
    /// Камеру открывают заново не только по кнопке, и выключенная стабилизация не должна при этом включаться.
    @Locked private var isStabilizationWanted = true
    @Locked private var insetPlace = InsetPicture.Place(offsetX: 0, offsetY: 0, scale: 0.28)
    private var onInsetLost: (() -> Void)?
    /// Всё, что пересобирает съёмку, — строго по одному: смена камеры, настроек, поворота, уход в фон.
    private let cameraTurns = StreamTurns()
    /// От просьбы подключиться до конца отключения: лишний раз микшер в это время не меняют — у зрителей это пауза.
    @Locked private var isOnAir = false
    /// Следит, чтобы система не вернула камере частоту формата; у каждой камеры свой.
    @MainActor
    private var frameRateGuard: FrameRateGuard?
    /// На каком микшере микрофон. Не просто «подключён»: при смене микшера он должен переехать.
    @Locked private var microphoneMixer: MediaMixer?
    @Locked private var isMicrophoneWanted = false
    /// Аудиосессия поднята — повторно не трогаем, она общая на всё приложение.
    private var audioSessionActive = false
    /// Ориентация, уже отданная микшеру; nil — ещё ни разу, значит ставим и при неизвестной.
    @MainActor
    private var appliedOrientation: AVCaptureVideoOrientation?
    /// Каким боком держат телефон, см. [setFrameTop].
    @Locked private var frameOrientation = AVCaptureVideoOrientation.landscapeRight

    /// Последний снимок статистики: Kotlin спрашивает синхронно, а HaishinKit отдаёт её async.
    @Locked private var cachedStats: BridgeStats?
    private var watcher: Task<Void, Never>?
    private var onDisconnected: ((String?) -> Void)?
    /// Отключение по просьбе контроллера — не обрыв, сообщать о нём не надо.
    private var closingOnPurpose = false
    private let overlay: OverlayOutput
    let faces = FaceTap()
    private let cameraParking = CameraParking()
    private let turns = StreamTurns()
    /// Свёрнуты ли мы и нужна ли в фоне камера. Меняются сразу, а исполняет их [syncCamera], когда бы ни дошла очередь:
    /// приложение могло заснуть с невыполненным «отпустить», и на возврате оно убрало бы уже нужную камеру.
    @Locked private var isInBackground = false
    /// Открыто ли окошко «картинки в картинке».
    @Locked private var isWindowOpen = false
    @Locked private var isCameraReleased = false {
        didSet { onCameraAway?(KotlinBoolean(bool: isCameraReleased)) }
    }
    private var onCameraAway: ((KotlinBoolean) -> Void)?

    override init() {
        insetPicture = InsetPicture()
        overlay = OverlayOutput(insetPicture, faces, preview)
        super.init()
        InBandCodecFactory.shared.onFirstKey { [liveResize] in liveResize.onFirstKey($0) }
        InBandCodecFactory.shared.onEncoding { [weak self] in self?.frameGate?.onEncoding(at: $0) }
        cameraTurns.next { [self] _ in
            await mixer.addOutput(overlay)
            await applyOrientation()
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
                syncCamera()
            }
        }
        for name in [Notification.Name.AVCaptureSessionRuntimeError, .AVCaptureSessionWasInterrupted] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { [weak self] in self?.onCaptureTrouble($0) }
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
        openCameras(mainId: id, insetId: nil) { error, _ in done(error) }
    }

    func openCameras(mainId: String, insetId: String?, done: @escaping (String?, KotlinBoolean) -> Void) {
        cameraTurns.next { [self] _ in
            guard let main = AVCaptureDevice(uniqueID: mainId) else {
                done("camera \(mainId) not found", KotlinBoolean(bool: inset != nil))
                return
            }
            var failure: String?
            do {
                try await openOrAlone(main, with: insetId.flatMap { AVCaptureDevice(uniqueID: $0) })
            } catch {
                failure = String(describing: error)
            }
            // пока открывали, приложение могли свернуть или вернуть
            await parkOrReturnCamera()
            done(failure, KotlinBoolean(bool: inset != nil))
        }
    }

    func setInsetShown(shown: Bool) {
        isInsetShown = shown
        insetPicture.setShown(shown)
        // зрители врезку уже не видят, а саму камеру трогаем в свою очередь и по последней просьбе
        cameraTurns.next { [self] _ in await inset?.setShown(isInsetShown) }
        mirrorPreview()
    }

    func setInsetPlace(offsetX: Float, offsetY: Float, scale: Float) {
        let place = InsetPicture.Place(offsetX: offsetX, offsetY: offsetY, scale: scale)
        insetPlace = place
        insetPicture.setPlace(place)
    }

    func setOnInsetLost(listener: @escaping () -> Void) {
        onInsetLost = listener
    }

    /// Вдвоём не вышло — снимаем одной: эфир важнее врезки.
    private func openOrAlone(_ main: AVCaptureDevice, with second: AVCaptureDevice?) async throws {
        if let second {
            do {
                return try await open(main, with: second, forPair: true)
            } catch {
                NSLog("[Inset] вдвоём не открылись, снимаем одной: %@", String(describing: error))
            }
            // отказ пришёл до пересборки, камера как снимала, так и снимает: открывать её заново — лишняя пауза в эфире
            if isOnAir, !isPairMixer, currentCamera == main { return }
        }
        // камера и одна работает в сеансе на двоих, а менять его посреди эфира — ещё одна пауза
        if isOnAir, isPairMixer {
            do {
                return try await open(main, with: nil, forPair: true)
            } catch {
                NSLog("[Inset] сеанс на двоих не держит и одну: %@", String(describing: error))
            }
        }
        try await open(main, with: nil, forPair: false)
    }

    private func open(_ main: AVCaptureDevice, with second: AVCaptureDevice?, forPair isPair: Bool) async throws {
        if isPair != isPairMixer {
            // начать запись заново из фона iOS не даёт: эфир остался бы без звука
            guard !isOnAir || !isInBackground else { throw BridgeError.inBackground }
            // звонок забрал микрофон, и HaishinKit снимает без него; новый сеанс с микрофоном до конца звонка не запустится
            if isOnAir, await isMicrophoneTaken() { throw BridgeError.microphoneTaken }
            // проверяем до пересборки, чтобы не заплатить паузой за отказ
            guard !isPair || pairFormat(of: main) != nil else { throw InsetCamera.InsetError.noFormat }
            await replaceMixer(forPair: isPair)
        }
        isStartPending = true
        cameraParking.forget()
        if isPair {
            try await attachPair(on: mixer, main, second)
        } else {
            try await attachAlone(main, to: mixer)
        }
        currentCamera = main
        openedLook = CaptureLook(size: captureSize, frameRate: frameRate)
        mirrorPreview()
        NSLog("[Camera] стабилизация: %@", Self.name(Self.lowLatencyStabilization(for: main)))
        // AVCaptureSession по умолчанию сама переписывает общую аудиосессию под себя
        // и теряет наши опции — в том числе mixWithOthers, из-за чего глохла бы
        // чужая музыка. Запрещаем один раз, до того как поднимем свою.
        await mixer.configuration { session in
            session.automaticallyConfiguresApplicationAudioSession = false
            // Камера и в свёрнутом приложении, пока видно окошко «картинки в картинке». Включать можно
            // только до запуска сессии; HaishinKit при этом сам перестаёт снимать камеру в фоне.
            if session.isMultitaskingCameraAccessSupported { session.isMultitaskingCameraAccessEnabled = true }
            NSLog("[Camera] камера в фоне: %@", session.isMultitaskingCameraAccessEnabled ? "да" : "нет")
        }
        try await mixer.setFrameRate(frameRate)
        await applyCameraFrameRate()
        await watchFrameRate(of: main)
        await applyOrientation()
        // Без этого MediaMixer не запускает сессию захвата: ни превью, ни кадров в эфир.
        // Повторный вызов безопасен — внутри выход по isRunning.
        await mixer.startRunning()
        // прошлая попытка могла остановить сеанс из двух камер, а микшер считает, что он идёт
        if isPair { await mixer.startCapturing() }
        isStartPending = await !mixer.isCapturing
        // о неподъёмной паре система сообщает только тем, что съёмка не началась. Когда приложение сворачивают, она не начнётся
        // и у исправной: её запустит окошко или возвращение. Камеру система отбирает раньше, чем говорит о фоне, — смотрим сами
        if second != nil, await !mixer.isCapturing, await UIApplication.shared.applicationState == .active { throw InsetCamera.InsetError.notStarted }
    }

    private func attachAlone(_ main: AVCaptureDevice, to mixer: isolated MediaMixer) async throws {
        var session: AVCaptureSession?
        mixer.configuration { session = $0 }
        session?.beginConfiguration()
        defer {
            if let session { parkIfReleased(session) }
            session?.commitConfiguration()
        }
        try await attach(main, to: mixer)
    }

    private func attach(_ main: AVCaptureDevice, to mixer: isolated MediaMixer) async throws {
        let isStabilized = isStabilizationWanted
        try await mixer.attachVideo(main, track: 0) { unit in
            // стабилизация по умолчанию включена, как и на Android; экран может выключить
            unit.preferredVideoStabilizationMode = isStabilized ? Self.lowLatencyStabilization(for: main) : .off
            // Зеркалить захват нельзя: HaishinKit раскатывает флаг на коннекты
            // AVCaptureVideoDataOutput, а оттуда кадр идёт и в превью, и в кодер —
            // зрители получали бы надписи задом наперёд. Зеркалим только превью.
        }
    }

    /// Обе камеры за одну пересборку сеанса: каждая стоит паузы в картинке и звуке.
    ///
    /// Внутри микшера, не выпуская его: посреди пересборки он мог бы перезапустить упавший сеанс, а система отвечает на это
    /// падением приложения.
    private func attachPair(on mixer: isolated MediaMixer, _ main: AVCaptureDevice, _ second: AVCaptureDevice?) async throws {
        var found: AVCaptureSession?
        mixer.configuration { found = $0 }
        guard let session = found as? AVCaptureMultiCamSession else { throw BridgeError.notForPair }
        do {
            session.beginConfiguration()
            defer {
                parkIfReleased(session)
                session.commitConfiguration()
            }
            // сперва освободить: при обмене местами основной становится та камера, что была врезкой
            inset?.detach(from: session)
            inset = nil
            insetPicture.clear()
            try setPairFormat(main)
            try await attach(main, to: mixer)
            var isAttached = false
            try mixer.configuration(video: 0) { unit in
                isAttached = unit.connection.map(session.connections.contains) ?? false
            }
            // HaishinKit об отказе сеанса молчит
            guard isAttached else { throw InsetCamera.InsetError.refused }
            if let second {
                let camera = try InsetCamera(second, into: insetPicture)
                // до подключения: не выйдет на полпути — убирать её всё равно нам
                inset = camera
                try camera.attach(
                    to: session, size: insetSize, frameRate: frameRate, orientation: frameOrientation, isShown: isInsetShown
                )
            }
        }
        NSLog("[Inset] нагрузка %.2f, нагрев %.2f", session.hardwareCost, session.systemPressureCost)
        guard session.hardwareCost <= 1 else { throw InsetCamera.InsetError.tooHeavy }
    }

    /// Врезка в кадре камеры. Кадр эфира на слабой сети уменьшает уже кодер — вместе с врезкой.
    private var insetSize: CGSize {
        let rect = InsetRules.shared.place(
            offsetX: 0, offsetY: 0, scale: insetPlace.scale, frameWidth: Int32(captureSize.width), frameHeight: Int32(captureSize.height)
        )
        return CGSize(width: Int(rect.width), height: Int(rect.height))
    }

    private func pairFormat(of device: AVCaptureDevice) -> AVCaptureDevice.Format? {
        MultiCamFormat.of(device, width: Int32(captureSize.width), height: Int32(captureSize.height), frameRate: frameRate)
    }

    /// Готовый размер сеанса («1080p») для двух камер не действует — формат ставим сами.
    private func setPairFormat(_ device: AVCaptureDevice) throws {
        guard let format = pairFormat(of: device) else { throw InsetCamera.InsetError.noFormat }
        guard device.activeFormat != format else { return }
        try device.lockForConfiguration()
        device.activeFormat = format
        device.unlockForConfiguration()
    }

    /// Сеанс на одну камеру и на две — разные, один в другой не превращается. Прошлый сперва останавливаем: камеру двоим не дадут.
    /// На экране и в эфире это время стоит последний кадр. Соединение с сервером не трогаем: микрофон и эфир переезжают на новый.
    private func replaceMixer(forPair isPair: Bool) async {
        let old = mixer
        await old.stopRunning()
        // сеанс, который не смог начаться, HaishinKit считает стоящим и не останавливает, а система запустила бы его позже
        var stale: AVCaptureSession?
        await old.configuration { stale = $0 }
        stale?.stopRunning()
        await detachMicrophone()
        if let airInput { await old.removeOutput(airInput) }
        await old.removeOutput(overlay)
        if let camera = inset {
            await old.configuration { camera.detach(from: $0) }
            inset = nil
        }
        insetPicture.clear()
        try? await old.attachVideo(nil, track: 0)
        let fresh = MediaMixer(captureSessionMode: isPair ? .multi : .single)
        // первым: эфир получает кадр уже с врезкой и оверлеями, экран — от него же
        await fresh.addOutput(overlay)
        await fresh.setVideoOrientation(frameOrientation)
        if !isPair { await fresh.setSessionPreset(sessionPreset) }
        // раньше микрофона: иначе система перепишет аудиосессию под себя
        await fresh.configuration { $0.automaticallyConfiguresApplicationAudioSession = false }
        mixer = fresh
        isPairMixer = isPair
        if isMicrophoneWanted { await attachMicrophone() }
        if let airInput { await fresh.addOutput(airInput) }
        NSLog("[Camera] съёмка %@", isPair ? "двумя камерами" : "одной камерой")
    }

    /// Сеанс из двух камер упал или одну из них отобрали из-за нагрева: остаёмся с основной.
    private func onCaptureTrouble(_ note: Notification) {
        guard note.object is AVCaptureMultiCamSession else { return }
        if note.name == .AVCaptureSessionWasInterrupted {
            let reason = (note.userInfo?[AVCaptureSessionInterruptionReasonKey] as? Int).flatMap(AVCaptureSession.InterruptionReason.init)
            NSLog("[Inset] съёмку прервали, причина %ld", reason?.rawValue ?? -1)
            guard reason == .videoDeviceNotAvailableDueToSystemPressure else { return }
        } else {
            let error = note.userInfo?[AVCaptureSessionErrorKey] as? AVError
            NSLog("[Inset] сбой съёмки: %@", String(describing: error))
            // систему съёмки перезапустили целиком: HaishinKit поднимет сеанс сам, камеры ни при чём
            guard error?.code != .mediaServicesWereReset else { return }
        }
        cameraTurns.next { [self] _ in
            guard let main = currentCamera else { return }
            guard inset != nil else {
                // уже остались с одной, пока ждали очереди, но сбой мог остановить и её
                if isPairMixer { await mixer.startCapturing() }
                return
            }
            do {
                try await openOrAlone(main, with: nil)
                await mixer.startCapturing()
            } catch {
                NSLog("[Inset] одной камерой не открылись: %@", String(describing: error))
            }
            await parkOrReturnCamera()
            onInsetLost?()
        }
    }

    /// Успеть до системы: отобрав камеру сама, она остановит и звук, а начать запись заново из фона iOS не даёт.
    /// Без эфира беречь нечего — камера остаётся в сессии, и система вернёт её сама.
    private func syncCamera() {
        cameraTurns.next { [self] _ in await parkOrReturnCamera() }
    }

    /// Внутри `beginConfiguration`/`commitConfiguration`: камеру, которую открывают уже свёрнутыми, сеанс не увидит вовсе.
    private func parkIfReleased(_ session: AVCaptureSession) {
        guard isCameraReleased, microphoneMixer != nil, !cameraParking.isParked else { return }
        cameraParking.park(session)
        NSLog("[Camera] свёрнуты без окошка: камера отпущена, звук идёт дальше")
    }

    private func parkOrReturnCamera() async {
        var stopped: AVCaptureSession?
        var isReturned = false
        await mixer.configuration { session in
            if isCameraReleased {
                parkIfReleased(session)
            } else if !isCameraReleased, cameraParking.isParked {
                cameraParking.restore(session)
                inset?.onReturned()
                isReturned = true
                if !session.isRunning { stopped = session }
            }
        }
        stopped?.startRunning()
        if isReturned { await applyCameraFrameRate() }
        // свернули посреди смены камеры: новый сеанс в фоне не начался, а если его подняла сама система, HaishinKit об этом
        // не знает. Идущему сеансу повторный запуск не вредит, а без нужды не запускаем: камера сейчас может быть у QR-сканера
        if isStartPending, !isInBackground, currentCamera != nil {
            await mixer.startRunning()
            await mixer.startCapturing()
            isStartPending = await !mixer.isCapturing
        }
    }

    func previewView() -> UIView { preview }

    /// Показывать кадры на экране или нет. Выключенное превью перестаёт получать кадры —
    /// иначе выключение ради охлаждения почти ничего бы не экономило. Так же сделано
    /// в Moblin: подача кадров в превью стоит под явным условием (VideoUnit.swift:916).
    func setPreviewEnabled(enabled: Bool) {
        // Сам слой не трогаем: он нужен живым, иначе «картинка в картинке»
        // не поднимется и эфир в фоне оборвётся. Флаг останавливает саму передачу кадра
        // в слой — это и есть вся работа, которую выключение превью должно убирать.
        Task { @MainActor in preview.isFeeding = enabled }
    }

    /// Фронтальную камеру стример видит зеркальной — как в зеркале, иначе двигаться неудобно.
    /// В эфир при этом уходит незеркальный кадр, как на Android, а надписи и на экране читаются — см. [OverlayOutput].
    private func mirrorPreview() {
        Task { @MainActor in
            preview.isMirrored = InsetRules.shared.mirrorsPreview(
                mainIsFront: currentCamera?.position == .front,
                insetShown: isInsetShown && inset != nil,
                inWindow: isWindowOpen
            )
        }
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
        isStabilizationWanted = enabled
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
        let isPair = isPairMixer
        do {
            try await mixer.configuration(video: 0) { unit in
                // QR-сканер открывает ту же камеру со своим форматом, а сеанс из двух камер обратно его не вернёт
                if isPair, let device = unit.device { try setPairFormat(device) }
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
        if let inset, !inset.holds(wanted) { inset.restoreFrameRate(wanted) }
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
        captureSize = config.height >= 1080 ? CGSize(width: 1920, height: 1080) : CGSize(width: 1280, height: 720)
        cameraTurns.next { [self] _ in
            // Пресет захвата по размеру кадра эфира: у HaishinKit по умолчанию 720p, и при
            // настройках 1080p камера отдавала бы 1280x720, а кодер растягивал их до 1920x1080.
            if !isPairMixer {
                await mixer.setSessionPreset(sessionPreset)
            } else if let main = currentCamera, openedLook != CaptureLook(size: captureSize, frameRate: frameRate) {
                let second = inset?.device
                try? await openOrAlone(main, with: second)
                await parkOrReturnCamera()
                if second != nil, inset == nil { onInsetLost?() }
            }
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

    private var sessionPreset: AVCaptureSession.Preset { captureSize.height >= 1080 ? .hd1920x1080 : .hd1280x720 }

    func connect(target: BridgeTarget, done: @escaping (String?) -> Void) {
        isOnAir = true
        turns.next { [self] isCurrent in
            await closeAll()
            // передумали, пока закрывался прошлый эфир: микрофон и окошко уже не поднимаем
            guard isCurrent() else { return done("отменено") }
            closingOnPurpose = false
            encoderSettings.restart()
            activateAudioSession()
            await MainActor.run { self.startPictureInPicture() }
            await onMixer { [self] in
                await attachMicrophone()
                // configure() проходит ещё при открытии экрана, а до выхода в эфир частоту мог сбросить
                // QR-сканер: он открывает ту же камеру второй сессией, и в эфир уходило 30 к/с вместо 24
                await applyCameraFrameRate()
            }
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
                if isCurrent() { isOnAir = false }
                done(String(describing: error))
            }
        }
    }

    func disconnect(done: @escaping () -> Void) {
        let closing = turns.next { [self] isCurrent in
            closingOnPurpose = true
            await closeAll()
            if isCurrent() { isOnAir = false }
        }
        Task {
            // прошлое подключение могло ещё не ответить; оно не выйдет в эфир, и кнопке ждать его незачем
            _ = await closing.finishes(within: 2)
            done()
        }
    }

    func setWindowWanted(wanted: Bool) {
        isWindowWanted = wanted
        // эфира нет — держать приложение в фоне больше незачем. Открывает окошко connect(): ему нужна поднятая аудиосессия
        if !wanted { Task { @MainActor in self.stopPictureInPicture() } }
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

    func setOverlay(
        pixels: UnsafeMutableRawPointer?, rowBytes: Int32, width: Int32, height: Int32,
        left: Int32, top: Int32, frameWidth: Int32, frameHeight: Int32
    ) {
        overlay.stamp.show(pixels.map {
            OverlayStamp.Picture(
                pixels: UnsafeRawPointer($0), rowBytes: Int(rowBytes), width: Int(width), height: Int(height),
                left: Int(left), top: Int(top), frameWidth: Int(frameWidth), frameHeight: Int(frameHeight)
            )
        })
    }

    func setOnDisconnected(listener: @escaping (String?) -> Void) {
        onDisconnected = listener
    }

    func setOnCameraAway(listener: @escaping (KotlinBoolean) -> Void) {
        onCameraAway = listener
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
        guard isWindowWanted, AVPictureInPictureController.isPictureInPictureSupported() else { return }
        if let pipController {
            pipController.canStartPictureInPictureAutomaticallyFromInline = true
            return
        }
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

    private func setWindowOpen(_ isOpen: Bool) {
        isWindowOpen = isOpen
        mirrorPreview()
    }

    /// Открытое окошко сначала закрываем и отпускаем только потом, см. pictureInPictureControllerDidStopPictureInPicture: брошенное
    /// открытым закрыть уже некому, и вместо превью до перезапуска стоит заглушка системы.
    private func stopPictureInPicture() {
        // новый эфир успели начать раньше, чем дошла очередь
        guard !isWindowWanted, let pipController else { return }
        pipController.canStartPictureInPictureAutomaticallyFromInline = false
        if pipController.isPictureInPictureActive {
            pipController.stopPictureInPicture()
        } else {
            dropPictureInPicture()
        }
    }

    private func dropPictureInPicture() {
        pipController?.contentSource = nil
        pipController = nil
        setWindowOpen(false)
    }

    /// Микрофон нужен только в эфире.
    ///
    /// До эфира звук отдавать некому: превью его не берёт, а захват всё равно крутил бы
    /// кольцевой буфер и пересчёт формата несколько десятков раз в секунду — зря греющая
    /// работа всё время, пока открыт экран эфира.
    private func attachMicrophone() async {
        isMicrophoneWanted = true
        let target = mixer
        guard microphoneMixer !== target else { return }
        await detachMicrophone()
        // Bluetooth-гарнитура пишет на 16–24 кГц, а на время мема микрофоном становится телефон. Без своей частоты кодер
        // начинал бы заново дважды на каждый мем, а HaishinKit каждый раз дописывал бы в таблицу MPEG-TS ещё одну дорожку.
        await target.setAudioMixerSettings(AudioMixerSettings(sampleRate: 48_000))
        do {
            try await target.attachAudio(AVCaptureDevice.default(for: .audio))
            microphoneMixer = target
        } catch {
            NSLog("[Audio] микрофон не подключился: %@", String(describing: error))
        }
    }

    private func detachMicrophone() async {
        guard let holder = microphoneMixer else { return }
        microphoneMixer = nil
        try? await holder.attachAudio(nil)
    }

    /// Подключали, а в сеансе его нет: на время звонка HaishinKit убирает микрофон сам.
    private func isMicrophoneTaken() async -> Bool {
        guard let holder = microphoneMixer else { return false }
        var isThere = false
        await holder.configuration { session in
            isThere = session.inputs.contains { ($0 as? AVCaptureDeviceInput)?.device.hasMediaType(.audio) == true }
        }
        return !isThere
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
        await addAirOutput(gate)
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

    private func addAirOutput(_ output: any MediaMixerOutput) async {
        let input = ForwardOnlyOutput(output)
        airInput = input
        await onMixer { [self] in
            // пока ждали очереди, эфир могли закрыть
            if airInput === input { await mixer.addOutput(input) }
        }
    }

    /// Подключить или отключить эфир у микшера. В очереди камеры: включи в этот миг вторую — микшер сменится, и микрофон
    /// остался бы на прошлом. Дольше трёх секунд не ждём: камера могла зависнуть, а закрыть эфир нужно всё равно.
    private func onMixer(_ action: @escaping () async -> Void) async {
        if await !cameraTurns.next({ _ in await action() }).finishes(within: 3) { NSLog("[Stream] камера занята, эфир её не ждёт") }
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
        await addAirOutput(stream)
        rtmpConnection = connection
        rtmpStream = stream
        _ = try await connection.connect(base)
        guard isCurrent() else { throw BridgeError.cancelled }
        _ = try await stream.publish(name)
    }

    /// Снимок статистики для Kotlin и проверка, что соединение живо. Пять раз в секунду — так же часто, как её ждёт автобитрейт.
    private func startWatching() {
        watcher?.cancel()
        let fresh = srtConnection.flatMap(SrtStats.init)
        if srtConnection != nil, fresh == nil { NSLog("[Srt] свежей статистики нет, остаётся раз в секунду") }
        watcher = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 200_000_000)
                guard let self else { return }
                let alive: Bool
                if let connection = srtConnection {
                    alive = await connection.connected
                    let cached = await connection.performanceData
                    if let data: any SrtCounters = fresh?.read() ?? cached {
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
        let input = airInput
        airInput = nil
        isMicrophoneWanted = false
        await onMixer { [self] in
            // эфира нет — микрофон можно отпустить, слушать его некому
            await detachMicrophone()
            if let input { await mixer.removeOutput(input) }
        }
        let (stream, connection) = (srtStream, srtConnection)
        let closing = Task {
            if let stream { _ = try? await stream.close() }
            if let connection { await connection.close() }
        }
        // Поток может стоять в очереди за кодером, который не отвечает. Кнопка «Завершить» ждать его не должна:
        // он закроется сам, как только кодер отпустит
        if await !closing.finishes(within: 2) { NSLog("[Stream] поток не закрылся за 2 с, закроется сам") }
        if let stream = rtmpStream {
            _ = try? await stream.close()
        }
        if let connection = rtmpConnection { try? await connection.close() }
        frameGate = nil
        srtStream = nil
        srtConnection = nil
        rtmpStream = nil
        rtmpConnection = nil
    }

    func setFrameTop(toRight: Bool) {
        frameOrientation = toRight ? .landscapeLeft : .landscapeRight
        cameraTurns.next { [self] _ in await applyOrientation() }
    }

    /// Эфир всегда горизонтальный, а каким боком держат телефон, решает общий код (ScreenOrientation.kt).
    @MainActor
    private func applyOrientation() async {
        let orientation = frameOrientation
        guard orientation != appliedOrientation else { return }
        appliedOrientation = orientation
        await rotate(on: mixer, to: orientation)
        // видно ли, что поворот реально доехал до коннектов захвата
        try? await mixer.configuration(video: 0) { unit in
            let supported = unit.output?.connections.map { $0.isVideoOrientationSupported } ?? []
            let applied = unit.output?.connections.map { $0.videoOrientation.rawValue } ?? []
            NSLog("[Orient] просим=%ld поддержка=%@ стало=%@",
                  orientation.rawValue,
                  String(describing: supported), String(describing: applied))
        }
    }

    /// Обе камеры за одну пересборку сеанса: по отдельности картинка замирала бы дважды. Внутри микшера — как в [attachPair].
    private func rotate(on mixer: isolated MediaMixer, to orientation: AVCaptureVideoOrientation) {
        guard let inset else { return mixer.setVideoOrientation(orientation) }
        var session: AVCaptureSession?
        mixer.configuration { session = $0 }
        session?.beginConfiguration()
        defer { session?.commitConfiguration() }
        inset.setOrientation(orientation)
        mixer.setVideoOrientation(orientation)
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
        case notForPair
        case inBackground
        case microphoneTaken
    }

    private struct CaptureLook: Equatable {
        let size: CGSize
        let frameRate: Double
    }
}

/// Возвращает камере частоту эфира, если её сбросила система.
///
/// Сбрасывает она молча: при смене формата, пресета и добавлении входа в сессию, в том числе в чужую
/// (QR-сканер открывает ту же камеру). Без присмотра
/// камера снимала бы 30 к/с при 24 в настройках до следующего переподключения.
@MainActor
final class FrameRateGuard {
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

/// Стоит у микшера первым и впечатывает эффект на лицах, врезку и оверлеи в кадр, пока его не получил эфир. Экран получает кадр отсюда же.
private final class OverlayOutput: MediaMixerOutput, @unchecked Sendable {
    let videoTrackId: UInt8? = UInt8.max
    let audioTrackId: UInt8? = nil
    let stamp = OverlayStamp()
    private let inset: InsetPicture
    private let faces: FaceTap
    private let screen: PreviewView
    private let screenFrames = ScreenFrames()
    private var isRefusalLogged = false

    init(_ inset: InsetPicture, _ faces: FaceTap, _ screen: PreviewView) {
        self.inset = inset
        self.faces = faces
        self.screen = screen
    }

    func selectTrack(_ id: UInt8?, mediaType: CMFormatDescription.MediaType) async {}

    func mixer(_ mixer: MediaMixer, didOutput buffer: AVAudioPCMBuffer, when: AVAudioTime) {}

    func mixer(_ mixer: MediaMixer, didOutput sampleBuffer: CMSampleBuffer) {
        // раньше всего: модель должна видеть чистый кадр, а врезка и оверлеи — лежать поверх эффекта
        faces.draw(into: sampleBuffer)
        // под оверлеями: шаги, поставленные поверх врезки, должны остаться видны
        inset.apply(to: sampleBuffer)
        let isMirrored = screen.isMirrored
        let own = isMirrored ? ownForScreen(sampleBuffer) : nil
        let isStamped = sampleBuffer.imageBuffer.map { stamp.apply(to: $0) } ?? true
        screen.show(own ?? sampleBuffer, isMirrored: isMirrored)
        guard !isStamped, !isRefusalLogged, let pixels = sampleBuffer.imageBuffer else { return }
        isRefusalLogged = true
        NSLog("[Overlay] формат кадра %u не поддержан, оверлеев в эфире нет", CVPixelBufferGetPixelFormatType(pixels))
    }

    /// Свой кадр экрану нужен, только когда он зеркальный и на нём есть оверлей. Камера остаётся зеркальной, а надпись читается и стоит там
    /// же, где у зрителей. Переворачивать ради неё весь кадр нельзя: мем или донат приходит сам, и картинка прыгала бы перед глазами.
    private func ownForScreen(_ sampleBuffer: CMSampleBuffer) -> CMSampleBuffer? {
        guard screen.isFeeding, stamp.hasPicture, let copy = screenFrames.copy(sampleBuffer) else { return nil }
        guard let pixels = copy.imageBuffer, stamp.apply(to: pixels, isFlipped: true) else { return nil }
        return copy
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
    func pictureInPictureControllerWillStartPictureInPicture(_: AVPictureInPictureController) { setWindowOpen(true) }

    func pictureInPictureControllerDidStopPictureInPicture(_: AVPictureInPictureController) {
        setWindowOpen(false)
        if !isWindowWanted { dropPictureInPicture() }
    }

    func pictureInPictureController(_: AVPictureInPictureController, failedToStartPictureInPictureWithError _: Error) { setWindowOpen(false) }

    func pictureInPictureControllerDidStartPictureInPicture(_ controller: AVPictureInPictureController) {
        // Свернули и сразу вернулись: окошко открылось позже, чем мы проверили его на возврате. Или эфир за это время кончился
        if !isWindowWanted || UIApplication.shared.applicationState == .active { controller.stopPictureInPicture() }
        // Свернули очень быстро: окошко открылось уже после того, как камеру отпустили
        guard isCameraReleased else { return }
        isCameraReleased = false
        syncCamera()
    }

    /// Окошко закрывают крестиком: камеру система отберёт примерно через секунду.
    func pictureInPictureControllerWillStopPictureInPicture(_: AVPictureInPictureController) {
        guard isInBackground else { return }
        isCameraReleased = true
        syncCamera()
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
