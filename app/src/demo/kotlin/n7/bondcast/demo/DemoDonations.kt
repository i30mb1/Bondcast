package n7.bondcast.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import n7.bondcast.donations.Donation
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState

/** Донаты без DonationAlerts: один и тот же раз в двадцать секунд. Какой — [DemoScene.donation]. */
internal class DemoDonations(private val scene: DemoScene, private val scope: CoroutineScope) : DonationAlerts {

    override val state = MutableStateFlow(DonationsState.LIVE)
    override val donations = MutableSharedFlow<Donation>(extraBufferCapacity = 8)

    override fun start() {
        scope.launch {
            delay(2_000)
            while (true) {
                // по номеру донаты отличают друг от друга, и прошлый запуск демо их тоже помнит
                donations.emit(sample(System.currentTimeMillis()))
                delay(20_000)
            }
        }
    }

    override suspend fun login(open: (url: String) -> Unit) = DonationsLogin.DONE

    override fun logout() = Unit

    private fun sample(id: Long): Donation = when (scene.donation) {
        "long" -> Donation(id, "Александр Македонский", LONG, 12_345.5, "RUB")
        "anonymous" -> Donation(id, "", "Классный эфир, так держать!", 10.0, "USD")
        "voice" -> Donation(id, "Лена", "", 300.0, "RUB", voiceUrl = "https://example.com/voice.mp3")
        else -> Donation(id, "Лена", "Привет из Гродно! 👋", 500.0, "RUB")
    }

    private companion object {
        val LONG = ("Смотрю тебя с самого первого эфира и каждый раз радуюсь, как заново. Сходи, пожалуйста, на набережную, там сейчас " +
            "очень красиво, и передай привет моей бабушке: она тоже смотрит, просто стесняется написать в чат!").take(200)
    }
}
