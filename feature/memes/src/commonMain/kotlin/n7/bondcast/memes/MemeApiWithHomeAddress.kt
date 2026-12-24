package n7.bondcast.memes

import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.TelemetryAddress

/** Дома идёт на домашний адрес, на улице — на внешний. Домашняя дорога бесплатная, что бы ни говорил о сети телефон. */
internal class MemeApiWithHomeAddress(
    private val origin: MemeApi,
    private val route: HomeRoute,
) : MemeApi {

    override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
        val home = homeOf(server)
        return origin.list(server.at(home), rewards, have).also {
            // по выбранному адресу не дошло — перед повтором выберем заново
            if (it is ListReply.Silent) route.failed(home)
        }
    }

    override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
        val home = homeOf(server)
        return origin.file(server.at(home), file, offset, sink).also {
            if (it == FileReply.SILENT) route.failed(home)
        }
    }

    override suspend fun isFree(server: MemeServer): Boolean = origin.isFree(server) || homeOf(server) != null

    private suspend fun homeOf(server: MemeServer): String? = server.home?.let { route.hostFor(it) }

    private fun MemeServer.at(host: String?): MemeServer =
        if (host == null || home == null) this else copy(address = TelemetryAddress(host, home.homePort))
}
