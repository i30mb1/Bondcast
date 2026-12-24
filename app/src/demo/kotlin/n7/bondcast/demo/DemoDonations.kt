package n7.bondcast.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.donations.Donation
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Донаты без DonationAlerts: один и тот же раз в двадцать секунд, вход — без браузера. Что показать — [DemoScene.donation]. */
internal class DemoDonations(private val scene: DemoScene, private val scope: CoroutineScope) : DonationAlerts {

    override val state = MutableStateFlow(
        when (scene.donation) {
            "login", "failed" -> DonationsState.LOGGED_OUT
            "again" -> DonationsState.NEEDS_LOGIN
            "connecting" -> DonationsState.CONNECTING
            else -> DonationsState.LIVE
        },
    )
    override val donations = MutableSharedFlow<Donation>(extraBufferCapacity = 8)

    override fun start() {
        scope.launch {
            while (true) {
                state.first { it == DonationsState.LIVE }
                delay(2_000)
                // по номеру донаты отличают друг от друга, и прошлый запуск демо их тоже помнит
                donations.emit(sample(System.currentTimeMillis()))
                delay(18_000)
            }
        }
    }

    override suspend fun login(open: (url: String) -> Unit): DonationsLogin {
        delay(1_000)
        if (scene.donation == "failed") return DonationsLogin.FAILED
        state.value = DonationsState.CONNECTING
        scope.launch {
            delay(1_500)
            state.value = DonationsState.LIVE
        }
        return DonationsLogin.DONE
    }

    override fun logout() {
        state.value = DonationsState.LOGGED_OUT
    }

    private fun sample(id: Long): Donation = when (scene.donation) {
        "long" -> Donation(id, "Александр Македонский", LONG_DONATION, 12_345.5, "RUB")
        "anonymous" -> Donation(id, "", "Классный эфир, так держать!", 10.0, "USD")
        "voice" -> Donation(id, "Лена", "", 300.0, "RUB", voiceUrl = "https://example.com/voice.mp3")
        else -> Donation(id, "Лена", "Привет из Гродно! 👋", 500.0, "RUB")
    }
}

/** Прошлые донаты: те же записи, что пишет приложение. @param dir папка списка. */
internal class DemoDonationList(private val dir: File) {

    /** Сто донатов для сцены list; кто ещё не входил, начинает с пустого списка; остальные — с прошлого запуска. */
    fun prepare(scene: String) {
        val file = File(dir, "donations.json")
        when (scene) {
            "login", "failed" -> file.delete()
            "list" -> {
                dir.mkdirs()
                file.writeText(JSONArray(List(COUNT, ::saved)).toString())
            }
        }
    }

    /** Старые первыми, последний — четверть часа назад. */
    private fun saved(index: Int): JSONObject {
        val (name, text, amount) = SAMPLES[index % SAMPLES.size]
        return JSONObject()
            .put("id", index + 1L)
            .put("name", name)
            .put("text", text)
            .put("amount", amount)
            .put("currency", if (name.isEmpty()) "USD" else "RUB")
            .put("isVoice", name == "voice_fan")
            .put("at", System.currentTimeMillis() - (COUNT - index) * QUARTER_MS)
            .put("mark", if (index % 4 == 1) "NOT_SHOWN" else if (index % 9 == 0) "HEARD" else "SHOWN")
    }

    private companion object {
        const val COUNT = 100
        const val QUARTER_MS = 15 * 60_000L
        val SAMPLES = listOf(
            Triple("Лена", "Привет из Гродно! Покажи набережную", 500.0),
            Triple("Александр Македонский", LONG_DONATION, 1_000.0),
            Triple("", "", 10.0),
            Triple("toxa99", "А ты сегодня до скольки?", 150.0),
            Triple("voice_fan", "", 300.0),
        )
    }
}

private const val LONG_DONATION = "Смотрю тебя с самого первого эфира и каждый раз радуюсь, как заново. Сходи, пожалуйста, на набережную, " +
    "там сейчас очень красиво, и передай привет моей бабушке: она тоже смотрит, просто стесняется написать в чат!"
