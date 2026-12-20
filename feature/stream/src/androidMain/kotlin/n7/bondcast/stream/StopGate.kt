package n7.bondcast.stream

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.Volatile

/** Пропускает записи, пока открыто, а закрываясь, дожидается тех, что уже идут. Записи друг друга не ждут. */
internal class StopGate {
    private val lock = ReentrantReadWriteLock()

    @Volatile
    private var open = true

    fun open() {
        open = true
    }

    /** @return false — закрыто, [block] не выполнялся. */
    fun pass(block: () -> Unit): Boolean {
        // новые записи не пускаем сразу: иначе закрывающий мог бы ждать их без конца
        if (!open) return false
        val reading = lock.readLock()
        reading.lock()
        try {
            if (!open) return false
            block()
            return true
        } finally {
            reading.unlock()
        }
    }

    /** @return false — чья-то запись не кончилась за [timeoutMs], дальше ждать нельзя: остановка эфира не должна повиснуть. */
    fun close(timeoutMs: Long): Boolean {
        open = false
        val writing = lock.writeLock()
        if (!writing.tryLock(timeoutMs, TimeUnit.MILLISECONDS)) return false
        writing.unlock()
        return true
    }
}
