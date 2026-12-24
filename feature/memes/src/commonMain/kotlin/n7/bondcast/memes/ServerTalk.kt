package n7.bondcast.memes

import n7.bondcast.home.HomeRoute

/**
 * Вопрос своему серверу: заголовки и подпись — docs/telemetry.md.
 *
 * @param stamp с этой строки начинается то, что подписано в ответе: ответ на другой вопрос не подойдёт.
 * @param waitMs сколько сервер может молчать. @param limitMs сколько ждать ответ целиком; null — пока он идёт. @param body тело вопроса с этим nonce.
 */
public class ServerQuestion(
    public val path: String,
    public val session: String,
    public val stamp: String,
    public val maxReply: Long,
    public val waitMs: Long = 15_000,
    public val limitMs: Long? = null,
    public val body: (nonce: String) -> ByteArray,
)

public sealed interface ServerReply {
    /** Ответил свой сервер: подпись сошлась. */
    public class Own(public val bytes: ByteArray) : ServerReply {
        public val text: String get() = bytes.decodeToString()
    }

    /** Отказ с этим кодом. Подписи у него нет. */
    public data class Refused(val code: Int) : ServerReply
    public data class Silent(val cause: String) : ServerReply
}

/** Не бросает, кроме отмены. */
public interface ServerTalk {
    public suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply
}

/** Дома идёт на домашний адрес, на улице — на внешний. */
internal class ServerTalkWithHomeAddress(private val origin: ServerTalk, private val route: HomeRoute) : ServerTalk {

    override suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply {
        val home = route.homeOf(server)
        return origin.ask(server.at(home), question).also {
            // по выбранному адресу не дошло — перед повтором выберем заново
            if (it is ServerReply.Silent) route.failed(home)
        }
    }
}
