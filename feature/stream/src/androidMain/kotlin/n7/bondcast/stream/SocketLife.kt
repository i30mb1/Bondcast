package n7.bondcast.stream

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.Volatile

/**
 * Открыто ли соединение — и кто об этом сказал последним.
 *
 * Сервер может отказать («поток занят») в тот самый миг, когда мы отмечаем соединение открытым. Отметь мы его после
 * отказа — StreamPack на каждой следующей попытке видел бы «уже открыто» и не слал бы в сеть ни пакета: эфир не
 * вернулся бы до перезапуска приложения.
 */
internal class SocketLife {

    private val _isOpen = MutableStateFlow(false)
    val isOpen = _isOpen.asStateFlow()

    // пишется из потока завершения сокета, читается из потока подачи кодера: без @Volatile обрыв виден с задержкой
    @Volatile
    var death: Throwable? = null
        private set

    fun onConnecting() {
        death = null
        _isOpen.value = false
    }

    /** Сначала причина, потом флаг: [onConnected] проверяет их в обратном порядке, и отказ не теряется никогда. */
    fun onDied(cause: Throwable?) {
        death = cause ?: IllegalStateException("SRT socket closed")
        _isOpen.value = false
    }

    /** @return почему соединение не состоялось; null — открыто. */
    fun onConnected(): Throwable? {
        _isOpen.value = true
        return death?.also { _isOpen.value = false }
    }

    fun onClosed() {
        _isOpen.value = false
    }
}
