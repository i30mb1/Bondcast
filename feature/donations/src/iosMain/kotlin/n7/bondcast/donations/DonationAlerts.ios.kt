package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import n7.bondcast.secrets.secretStore

/** null — номера приложения ещё нет, см. [DONATIONS_APP_ID]. */
public fun donationAlerts(appId: String = DONATIONS_APP_ID): DonationAlerts? =
    if (appId.isEmpty()) null else donationAlerts(HttpClient(Darwin) { install(WebSockets) }, secretStore(MEMORY_NAME), appId)
