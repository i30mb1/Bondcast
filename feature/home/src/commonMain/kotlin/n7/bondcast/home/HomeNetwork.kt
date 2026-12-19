package n7.bondcast.home

/** Одна из сетей телефона: вопрос уходит именно через неё, а не через ту, что система считает главной. */
public interface HomeNetwork {

    /** Меняется вместе с сетью: подтверждение, полученное в одной, в другой ничего не значит. */
    public val key: Any

    /**
     * Соединиться по TCP, отправить [request] и прочитать всё, что ответят, пока собеседник не закроет соединение.
     * null — не вышло. Отмена закрывает соединение сразу.
     */
    public suspend fun exchange(host: String, port: Int, request: ByteArray): ByteArray?
}

/** Больше наш сервер не отвечает, а чужой пусть не занимает память. */
internal const val MAX_REPLY_BYTES = 8 * 1024
internal const val CONNECT_TIMEOUT_MS = 3_000
