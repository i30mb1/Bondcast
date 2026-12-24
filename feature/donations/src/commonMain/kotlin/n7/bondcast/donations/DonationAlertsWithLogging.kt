package n7.bondcast.donations

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log

/** Имён, сумм и текста в журнале нет: его прикладывают к жалобам. */
internal class DonationAlertsWithLogging(private val real: DonationAlerts) : DonationAlerts by real {

    init {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { real.state.collect { Log.i(TAG, "донаты → $it") } }
        scope.launch { real.donations.collect { Log.i(TAG, "донат ${it.id}${if (it.isLate) ", догнали" else ""}") } }
    }

    override fun login(token: String) {
        Log.i(TAG, "вход")
        real.login(token)
    }

    override fun logout() {
        Log.i(TAG, "выход")
        real.logout()
    }

    private companion object {
        const val TAG = "Donations"
    }
}
