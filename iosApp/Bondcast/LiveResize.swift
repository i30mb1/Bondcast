import CoreGraphics
import Foundation

/// Смена размера кадра посреди эфира: ждёт первого ключевого кадра нового размера и отвечает ровно один раз.
///
/// Ключевой кадр может не прийти вовсе: соединение оборвалось, а HaishinKit об этом молчит. Поэтому у каждой смены есть
/// предел, а не вышедшая возвращает прежний размер — иначе следующая же смена битрейта применила бы новый.
///
/// Камера молчит (приложение свёрнуто) — это не неудача: кодер уже новый, и первый же её кадр выйдет ключевым и нужного
/// размера. Ответили бы false — лестница после двух таких ответов выключилась бы до конца эфира.
final class LiveResize: @unchecked Sendable {
    /// Меньше, чем ждёт общий код (BridgeLiveResizeTract.RESIZE_WAIT_MS): ответить успеваем сами.
    private static let maxWaitNanos: UInt64 = 2_000_000_000

    private struct Change {
        let id: Int
        let size: CGSize
        /// Сколько кадров ушло в кодер до смены.
        let pictures: Int
        let done: (Bool) -> Void
    }

    private let settings: EncoderSettings
    private let passedPictures: () -> Int
    private let apply: () async throws -> Void
    private let lock = NSLock()
    private var change: Change?
    private var lastId = 0
    /// Кадр, который сейчас в эфире.
    private var onAir: CGSize

    /// @param passedPictures сколько кадров ушло в кодер с начала эфира
    /// @param apply отдать настройки идущему эфиру
    init(settings: EncoderSettings, passedPictures: @escaping () -> Int, apply: @escaping () async throws -> Void) {
        self.settings = settings
        self.passedPictures = passedPictures
        self.apply = apply
        onAir = settings.fullSize
    }

    func resize(to size: CGSize, done: @escaping (Bool) -> Void) {
        let pictures = passedPictures()
        let (superseded, id): (Change?, Int?) = lock.withLock {
            let superseded = change
            // такой уже в эфире — нового кодера не будет, и ключевого кадра ждать неоткуда
            if superseded == nil, size == onAir { return (nil, nil) }
            lastId += 1
            change = Change(id: lastId, size: size, pictures: pictures, done: done)
            settings.setVideoSize(size)
            return (superseded, lastId)
        }
        superseded?.done(false)
        guard let id else {
            done(true)
            return
        }
        Task {
            do {
                try await apply()
                try await Task.sleep(nanoseconds: Self.maxWaitNanos)
            } catch {
                NSLog("[Resize] кодер %.0fx%.0f не создан: %@", size.width, size.height, String(describing: error))
                await giveUp(id)
                return
            }
            if !acceptWithoutPicture(id) { await giveUp(id) }
        }
    }

    /// Кодер отдал упаковщику первый ключевой кадр этого размера.
    func onFirstKey(_ size: CGSize) {
        let finished: Change? = lock.withLock {
            onAir = size
            guard let current = change, current.size == size else { return nil }
            change = nil
            return current
        }
        guard let finished else { return }
        NSLog("[Resize] в эфире %.0fx%.0f", size.width, size.height)
        finished.done(true)
    }

    /// Эфир кончился, оборвался или начинается заново: ждать больше нечего, следующий начнётся с полного кадра.
    func reset() {
        let unfinished = lock.withLock {
            defer { change = nil }
            onAir = settings.fullSize
            settings.setVideoSize(onAir)
            return change
        }
        unfinished?.done(false)
    }

    /// С начала смены в кодер не ушло ни одного кадра — ждать ключевого не от кого.
    private func acceptWithoutPicture(_ id: Int) -> Bool {
        let pictures = passedPictures()
        let finished: Change? = lock.withLock {
            guard let current = change, current.id == id, current.pictures == pictures else { return nil }
            change = nil
            onAir = current.size
            return current
        }
        guard let finished else { return false }
        NSLog("[Resize] камера молчит, следующий кадр будет %.0fx%.0f", finished.size.width, finished.size.height)
        finished.done(true)
        return true
    }

    private func giveUp(_ id: Int) async {
        let failed: Change? = lock.withLock {
            guard let current = change, current.id == id else { return nil }
            change = nil
            settings.setVideoSize(onAir)
            return current
        }
        guard let failed else { return }
        NSLog("[Resize] %.0fx%.0f не вышло, остаётся прежний кадр", failed.size.width, failed.size.height)
        try? await apply()
        failed.done(false)
    }
}
