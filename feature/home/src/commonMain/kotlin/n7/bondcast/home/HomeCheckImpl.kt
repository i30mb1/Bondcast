package n7.bondcast.home

import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal class HomeCheckImpl(
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val nonce: () -> String = ::newNonce,
) : HomeCheck {

    override suspend fun ask(network: HomeNetwork, host: String, port: Int, password: String): HomeAnswer {
        val proof = HomeProof(password, nonce(), now())
        return proof.read(network.exchange(host, port, proof.request(host, port)))
    }
}

/** 122 случайных бита из системного источника: обычный Random можно предсказать. */
@OptIn(ExperimentalUuidApi::class)
private fun newNonce(): String = Uuid.random().toHexString()
