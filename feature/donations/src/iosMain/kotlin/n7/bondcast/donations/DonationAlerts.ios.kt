package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import n7.bondcast.secrets.secretStore

public fun donationAlerts(appId: String): DonationAlerts =
    donationAlerts(HttpClient(Darwin) { install(WebSockets) }, secretStore(MEMORY_NAME), appId)
