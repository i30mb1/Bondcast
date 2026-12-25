package n7.bondcast.faces

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.ByteVar
import platform.Metal.MTLBlitCommandEncoderProtocol
import platform.Metal.MTLBufferProtocol
import platform.Metal.MTLCommandBufferProtocol
import platform.Metal.MTLCommandBufferStatusCompleted
import platform.Metal.MTLCommandEncoderProtocol
import platform.Metal.MTLCommandQueueProtocol
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLRenderCommandEncoderProtocol
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLResourceStorageModeShared
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.posix.memcpy
import kotlin.time.Duration

/** Один буфер команд и открытый в нём проход: сразу бывает только один. Буфер заводится с первым проходом. */
internal class MetalCommands(private val queue: MTLCommandQueueProtocol) {

    private var commands: MTLCommandBufferProtocol? = null
    private var pass: MTLCommandEncoderProtocol? = null

    fun draw(descriptor: MTLRenderPassDescriptor): MTLRenderCommandEncoderProtocol {
        close()
        return checkNotNull(buffer().renderCommandEncoderWithDescriptor(descriptor)) { "проход не открылся" }.also { pass = it }
    }

    fun copy(work: MTLBlitCommandEncoderProtocol.() -> Unit) {
        close()
        checkNotNull(buffer().blitCommandEncoder()) { "копирование не открылось" }.also { pass = it }.work()
        close()
    }

    private fun buffer() = commands ?: checkNotNull(queue.commandBuffer()) { "очередь команд полна" }.also { commands = it }

    /** Закончить проход. */
    fun close() {
        pass?.endEncoding()
        pass = null
    }

    /** Недоделанное выбросить. */
    fun drop() {
        close()
        commands = null
    }

    /** Отдать чипу и не ждать. @return null — отдавать нечего. */
    fun send(): MTLCommandBufferProtocol? {
        close()
        return commands?.also { it.commit() }.also { commands = null }
    }

    /**
     * Отдать чипу и дождаться.
     *
     * @return сколько работал чип, с. @throws IllegalStateException не вышло или не успел за [limit]. Опоздавшее чип всё равно доделает,
     * но в свою память: кадра камеры он не касается.
     */
    fun finish(limit: Duration): Double {
        close()
        val sent = checkNotNull(commands) { "отдавать нечего" }
        commands = null
        val done = dispatch_semaphore_create(0)
        sent.addCompletedHandler { dispatch_semaphore_signal(done) }
        sent.commit()
        val isLate = dispatch_semaphore_wait(done, dispatch_time(DISPATCH_TIME_NOW, limit.inWholeNanoseconds)) != 0L
        check(!isLate) { "видеочип не успел за $limit" }
        check(sent.status == MTLCommandBufferStatusCompleted) { "видеочип отказал: ${sent.error?.localizedDescription}" }
        return sent.GPUEndTime() - sent.GPUStartTime()
    }
}

/**
 * Вершины кадра. За кадр один поток рисуют несколько раз, поэтому каждая порция ложится за прошлой, а не поверх. Прошлый кадр мог не
 * успеть к сроку и ещё читаться — буферов несколько, по кругу.
 */
@OptIn(ExperimentalForeignApi::class)
internal class VertexRing(private val device: MTLDeviceProtocol) {

    private val buffers = arrayOfNulls<MTLBufferProtocol>(FRAMES)
    private var turn = 0
    private var filled = 0

    /** Где лежит последняя порция. */
    var offset = 0
        private set

    /** Новый кадр. */
    fun next() {
        turn = (turn + 1) % FRAMES
        filled = 0
    }

    /** @return буфер с первыми [count] числами из [data], начиная с байта [offset]. */
    fun put(data: FloatArray, count: Int): MTLBufferProtocol {
        val size = count * Float.SIZE_BYTES
        var buffer = buffers[turn]
        if (buffer == null || filled + size > buffer.length.toInt()) {
            // прежний, если был, доживёт с командами, которые его читают
            val length = maxOf(size, FIRST, (buffer?.length?.toInt() ?: 0) * 2)
            buffer = checkNotNull(device.newBufferWithLength(length.convert(), MTLResourceStorageModeShared)) { "нет памяти под вершины" }
            buffers[turn] = buffer
            filled = 0
        }
        data.usePinned { memcpy(checkNotNull(buffer.contents()).reinterpret<ByteVar>() + filled.toLong(), it.addressOf(0), size.convert()) }
        offset = filled
        filled = (filled + size + ALIGN - 1) / ALIGN * ALIGN
        return buffer
    }

    private companion object {
        const val FRAMES = 3

        /** Обычному кадру с одним лицом хватает. */
        const val FIRST = 1 shl 19
        const val ALIGN = 256
    }
}
