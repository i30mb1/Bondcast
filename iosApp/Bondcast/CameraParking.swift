import AVFoundation

/// Камера, убранная из захвата, пока приложение свёрнуто без окошка «картинки в картинке».
///
/// Микрофон и камера живут в одной сессии. Без окошка система отбирает камеру и останавливает сессию целиком: звук
/// замолкает, приложению больше нечего делать в фоне, оно засыпает, и эфир обрывается. Без камеры сессия
/// продолжает писать звук. Соединения возвращаются те же самые, поэтому поворот и стабилизация не сбиваются.
final class CameraParking {
    private var inputs: [AVCaptureInput] = []
    private var outputs: [AVCaptureOutput] = []
    private var connections: [AVCaptureConnection] = []

    var isParked: Bool { !inputs.isEmpty }

    /// Звать внутри `beginConfiguration`/`commitConfiguration`.
    func park(_ session: AVCaptureSession) {
        guard !isParked else { return }
        inputs = session.inputs.filter { ($0 as? AVCaptureDeviceInput)?.device.hasMediaType(.video) == true }
        outputs = session.outputs.filter { $0 is AVCaptureVideoDataOutput }
        connections = outputs.flatMap(\.connections)
        connections.forEach(session.removeConnection)
        inputs.forEach(session.removeInput)
        outputs.forEach(session.removeOutput)
    }

    func restore(_ session: AVCaptureSession) {
        for input in inputs where session.canAddInput(input) { session.addInputWithNoConnections(input) }
        for output in outputs where session.canAddOutput(output) { session.addOutputWithNoConnections(output) }
        for connection in connections where session.canAddConnection(connection) { session.addConnection(connection) }
        forget()
    }

    /// Камеру сменили — возвращать прежнюю уже не надо.
    func forget() {
        inputs = []
        outputs = []
        connections = []
    }
}
