package n7.srtla.abr

public interface AbrController {
    public fun onSample(sample: AbrSample): AbrDecision

    /** Новое соединение: всё, что знали о сети, забываем. */
    public fun reset(startKbps: Int)

    /** Пользователь сдвинул пределы посреди эфира: сеть та же, знание о ней остаётся. */
    public fun updateConfig(config: AbrConfig)
}

/** @param voiceFirst движок умеет тонкий звук и замершую картинку, см. [Sparing]. */
public fun abrController(config: AbrConfig, voiceFirst: Boolean = false, log: (String) -> Unit = {}): AbrController {
    val careful = AbrControllerWithCarefulTop(AbrControllerWithProvenCeiling(AbrControllerImpl(config), config), config)
    val bitrate = AbrControllerWithQualityExtra(careful, config)
    return AbrControllerWithLogging(if (voiceFirst) AbrControllerWithVoiceFirst(bitrate, config) else bitrate, log)
}
