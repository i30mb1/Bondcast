package n7.bondcast.memes

import n7.bondcast.home.HomeRoute

/** Дома идёт на домашний адрес, на улице — на внешний. Домашняя дорога бесплатная, что бы ни говорил о сети телефон. */
internal class MemeApiWithHomeAddress(
    private val origin: MemeApi,
    private val route: HomeRoute,
) : MemeApi {

    override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
        val home = route.homeOf(server)
        return origin.list(server.at(home), rewards, have).also {
            // по выбранному адресу не дошло — перед повтором выберем заново
            if (it is ListReply.Silent) route.failed(home)
        }
    }

    override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
        val home = route.homeOf(server)
        return origin.file(server.at(home), file, offset, sink).also {
            if (it == FileReply.SILENT) route.failed(home)
        }
    }

    override suspend fun isFree(server: MemeServer): Boolean = origin.isFree(server) || route.homeOf(server) != null
}
