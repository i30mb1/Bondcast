package n7.srtla.abr

public interface AbrController {
    public fun onSample(sample: AbrSample): AbrDecision

    /** Новое соединение: всё, что знали о сети, забываем. */
    public fun reset(startKbps: Int)

    /** Пользователь сдвинул пределы посреди эфира: сеть та же, знание о ней остаётся. */
    public fun updateConfig(config: AbrConfig)
}

public fun abrController(config: AbrConfig, log: (String) -> Unit = {}): AbrController = 
    AbrControllerWithLogging(AbrControllerWithProvenCeiling(AbrControllerImpl(config), config), log)
