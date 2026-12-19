package n7.bondcast

import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.settings.isLocalNetworkHost

/**
 * «Проверить» с домашним адресом: сначала доступ к домашней сети. Без него запрос зависает, и
 * подсказка про порт на роутере увела бы не туда.
 */
internal class TelemetryControlWithLocalNetwork(
    private val delegate: TelemetryControl,
    private val access: LocalNetworkAccess,
) : TelemetryControl by delegate {

    override suspend fun check(settings: StreamSettings): TelemetryCheck {
        val local = settings.telemetryAddress?.let { isLocalNetworkHost(it.host) } == true
        return if (local && !access.request()) TelemetryCheck.NO_LOCAL_ACCESS else delegate.check(settings)
    }
}
