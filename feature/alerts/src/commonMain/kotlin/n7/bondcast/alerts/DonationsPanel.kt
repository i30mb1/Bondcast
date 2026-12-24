package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.SettingsRepository

/**
 * Раздел «Донаты» веб-панели: рассказывает ей о донатах и выполняет её команды — docs/donations.md, «Панель». Молчит, если своего
 * сервера нет или донатов нет в сборке. Методы можно звать из любого потока.
 */
public interface DonationsPanel {
    /** Один раз, на старте приложения. */
    public fun start()

    /** Приложение на экране: без эфира панель о донатах узнаёт, только пока оно открыто. */
    public fun onScreen(on: Boolean)
}

/** @param air идёт ли эфир. */
public fun donationsPanel(settings: SettingsRepository, talk: ServerTalk, desk: DonationDesk, air: Flow<Boolean>): DonationsPanel =
    DonationsPanelImpl(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
        desk = desk,
        settings = settings.settings,
        save = settings::saveDonations,
        talk = DonationsTalkWithLogging(DonationsTalkImpl(talk)),
        air = air,
    )
