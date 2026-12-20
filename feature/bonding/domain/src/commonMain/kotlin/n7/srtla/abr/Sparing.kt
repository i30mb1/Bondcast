package n7.srtla.abr

/**
 * Чем жертвуем ради голоса, когда сеть почти ничего не несёт. Голос важнее картинки: без неё зритель ещё слушает,
 * а рваный звук выключает.
 */
public data class Sparing(
    /** Звук сжат сильнее: речь разборчива, а места в сети занимает в два с половиной раза меньше. */
    val thinAudio: Boolean = false,
    /** Картинка замерла: кодер получает один и тот же кадр, чтобы уцелел звук. */
    val stillPicture: Boolean = false,
) {
    public companion object {
        public val None: Sparing = Sparing()
    }
}
