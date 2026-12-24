package n7.bondcast.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import n7.bondcast.alerts.DonationDesk
import n7.bondcast.alerts.DonationWords
import n7.bondcast.feature.stream.generated.resources.*
import org.jetbrains.compose.resources.getString

/**
 * Донаты, связанные с эфиром, — одинаково на Android и iPhone.
 *
 * @param cameraAway камеры в эфире нет, идёт только звук.
 */
public class DonationsOfStream(
    public val desk: DonationDesk,
    private val stream: StreamController,
    private val cameraAway: Flow<Boolean> = flowOf(false),
) {
    /** Один раз, на старте приложения. */
    public fun start() {
        desk.start()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { stream.memesAir(cameraAway).collect(desk::air) }
    }
}

/** Слова на карточке доната. Спрашиваем каждый раз: язык телефона могли сменить. */
public suspend fun donationWords(): DonationWords =
    DonationWords(anonymous = getString(Res.string.donation_anonymous), voice = getString(Res.string.donation_voice))
