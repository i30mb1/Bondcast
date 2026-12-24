package n7.bondcast.memes

import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.TelemetryAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class MemeApiWithHomeAddressTest {

    private val outside = TelemetryAddress("203.0.113.7", 5001)
    private val home = TelemetryAddress("192.168.31.133", 5000)
    private val server = MemeServer(outside, "k7m2pqrs", HomeServer(listOf(home.host), outside.host, outside.port, "k7m2pqrs"))
    private val file = MemeFile("b".repeat(64), 10)

    private var atHome = true
    private var unmetered = false
    private val asked = ArrayList<TelemetryAddress>()
    private val failed = ArrayList<String?>()

    private val api = MemeApiWithHomeAddress(
        object : MemeApi {
            override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
                asked += server.address
                return ListReply.Silent("обрыв")
            }

            override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
                asked += server.address
                return FileReply.DONE
            }

            override suspend fun isFree(server: MemeServer) = unmetered
        },
        object : HomeRoute {
            override suspend fun hostFor(server: HomeServer): String? = home.host.takeIf { atHome }
            override fun failed(host: String?) {
                failed += host
            }
            override fun forget() = Unit
        },
    )

    @Test
    fun `дома на домашний адрес а на улице на внешний`() = runTest {
        api.file(server, file, 0) { _, _ -> }
        atHome = false
        api.list(server, null, 0)
        assertEquals(listOf(home, outside), asked)
        assertEquals(listOf<String?>(null), failed)
    }

    @Test
    fun `дома качать можно даже если сеть считается платной`() = runTest {
        assertEquals(true, api.isFree(server))
        atHome = false
        assertEquals(false, api.isFree(server))
        unmetered = true
        assertEquals(true, api.isFree(server))
    }
}
