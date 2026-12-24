package n7.bondcast.memes

import n7.bondcast.logging.Log

internal class MemeApiWithLogging(private val origin: MemeApi) : MemeApi by origin {

    override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply =
        origin.list(server, rewards, have).also { reply ->
            val kind = when (reply) {
                is ListReply.Known -> "${reply.list.memes.size} мемов"
                ListReply.PanelOff -> "панель молчит"
                ListReply.WrongPassword -> "пароль не подошёл"
                ListReply.OldServer -> "сервер прежней версии"
                is ListReply.Silent -> "нет ответа, ${reply.cause}"
            }
            Log.i(TAG, "список: $kind (наград ${rewards?.size ?: "неизвестно"}, на телефоне $have)")
        }

    override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply =
        origin.file(server, file, offset, sink).also { Log.i(TAG, "файл ${file.sha256.take(8)}, ${file.size} Б с $offset: $it") }

    private companion object {
        const val TAG = "Memes"
    }
}
