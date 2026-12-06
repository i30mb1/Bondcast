@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.bonding.io

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import platform.posix.errno
import platform.posix.pipe
import platform.posix.read
import platform.posix.write

/**
 * Пробуждение poll() из чужого потока — аналог Selector.wakeup() на Android.
 * Читающий конец стоит в наборе poll io-потока, [wake] пишет в него байт.
 * Закрывает пайп тот, кто его создал (stop), и только когда io-поток уже завершился,
 * иначе запись могла бы уйти в чужой, переиспользованный дескриптор.
 */
internal class WakePipe private constructor(val readFd: Int, private val writeFd: Int) {

    private var closed = false

    fun wake() {
        if (closed) return
        memScoped {
            val one = allocArray<ByteVar>(1)
            write(writeFd, one, 1u)
        }
    }

    /** Вычитывает накопившиеся байты пробуждения. Только io-поток. */
    fun drain() {
        memScoped {
            val buf = allocArray<ByteVar>(DRAIN_BUF)
            do {
                val n = read(readFd, buf, DRAIN_BUF.toULong())
            } while (n > 0)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        platform.posix.close(readFd)
        platform.posix.close(writeFd)
    }

    companion object {
        private const val DRAIN_BUF = 64

        fun open(): WakePipe {
            val fds = memScoped {
                val arr = allocArray<IntVar>(2)
                if (pipe(arr) != 0) throw PosixException("pipe", errno)
                arr[0] to arr[1]
            }
            val wakePipe = WakePipe(fds.first, fds.second)
            try {
                setNonBlocking(fds.first)
                setNonBlocking(fds.second)
            } catch (t: Throwable) {
                wakePipe.close()
                throw t
            }
            return wakePipe
        }
    }
}
