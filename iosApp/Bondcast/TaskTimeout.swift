import Foundation

extension Task where Success == Void, Failure == Never {
    /// Дождаться конца, но не дольше срока. Опоздавшая задача продолжает работать сама.
    /// Обычная группа задач тут не годится: она не вернётся, пока не закончат все.
    func finishes(within seconds: Double) async -> Bool {
        await withCheckedContinuation { continuation in
            let answer = Once { continuation.resume(returning: $0) }
            Task<Void, Never> {
                await self.value
                answer(true)
            }
            Task<Void, Never> {
                try? await Task<Never, Never>.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
                answer(false)
            }
        }
    }
}

/// Пропускает только первый ответ.
private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private var action: ((Bool) -> Void)?

    init(_ action: @escaping (Bool) -> Void) { self.action = action }

    func callAsFunction(_ value: Bool) {
        let action = lock.withLock {
            defer { self.action = nil }
            return self.action
        }
        action?(value)
    }
}
