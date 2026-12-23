import Foundation
import libsrt
import SRTHaishinKit

/// Счётчики SRT-соединения в тот миг, когда спросили.
///
/// `SRTConnection.performanceData` — кэш, HaishinKit обновляет его раз в секунду. Автобитрейт замечал затор с опозданием, сеть
/// успевала забиться, и картинка вставала: в модели прогулки 53 с против 39 с, если спрашивать пять раз в секунду, как на
/// Android. Номер сокета HaishinKit наружу не отдаёт, поэтому берём его отражением. Поле переименуют — [read] вернёт nil, и
/// останется кэш.
struct SrtStats {
    private let socket: SRTSOCKET

    /// Звать после подключения: до него HaishinKit может завести другой сокет.
    init?(_ connection: SRTConnection) {
        guard
            let holder = Mirror(reflecting: connection).descendant("socket", "some"),
            let socket = Mirror(reflecting: holder).descendant("socket") as? SRTSOCKET, socket != SRT_INVALID_SOCK
        else {
            return nil
        }
        self.socket = socket
    }

    /// Закрытый сокет libsrt узнаёт сама и отвечает ошибкой: номера она не переиспользует.
    func read() -> CBytePerfMon? {
        var perf = CBytePerfMon()
        // не обнуляем: скорость libsrt считает с прошлого обнуления, а его раз в секунду делает HaishinKit
        return srt_bistats(socket, &perf, 0, 1) == SRT_ERROR ? nil : perf
    }
}

/// Одинаковые поля у свежего замера и у кэша HaishinKit.
protocol SrtCounters {
    var mbpsSendRate: Double { get }
    var msRTT: Double { get }
    var pktSndLossTotal: Int32 { get }
    var pktRetransTotal: Int32 { get }
    var pktSndDropTotal: Int32 { get }
    var msSndBuf: Int32 { get }
    var mbpsBandwidth: Double { get }
    var byteSentTotal: UInt64 { get }
    var byteRetransTotal: UInt64 { get }
    var pktFlightSize: Int32 { get }
    var pktRecvACKTotal: Int32 { get }
}

extension CBytePerfMon: SrtCounters {}
extension SRTPerformanceData: SrtCounters {}
