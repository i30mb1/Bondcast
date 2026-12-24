package n7.bondcast.donations

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import n7.bondcast.secrets.secretStore

/** null — номера приложения ещё нет, см. [DONATIONS_APP_ID]. */
public fun donationAlerts(context: Context, appId: String = DONATIONS_APP_ID): DonationAlerts? =
    if (appId.isEmpty()) null else donationAlerts(HttpClient(OkHttp) { install(WebSockets) }, secretStore(context, MEMORY_NAME), appId)
