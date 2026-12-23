import Foundation

/// Подключения и отключения эфира: строго по одному, и последняя просьба главнее.
///
/// «Завершить» сразу после «В эфир» приходило, пока подключение ещё шло: закрывать было нечего, а оно доходило до
/// конца, и эфир продолжался, хотя на экране его уже не было.
final class StreamTurns: @unchecked Sendable {
    /// Дольше прошлого не ждём: зависни оно, в эфир было бы не выйти до перезапуска. Само подключение SRT сдаётся через 3 с.
    private static let maxWait = 5.0

    private let lock = NSLock()
    private var last: Task<Void, Never>?
    private var number = 0

    /// @param action получает проверку «просьба ещё в силе»; нет — следующая уже ждёт, и закроет всё она
    @discardableResult
    func next(_ action: @escaping (_ isCurrent: @escaping () -> Bool) async -> Void) -> Task<Void, Never> {
        lock.withLock {
            number += 1
            let mine = number
            let previous = last
            let task = Task {
                _ = await previous?.finishes(within: Self.maxWait)
                await action { [self] in lock.withLock { number == mine } }
            }
            last = task
            return task
        }
    }
}
