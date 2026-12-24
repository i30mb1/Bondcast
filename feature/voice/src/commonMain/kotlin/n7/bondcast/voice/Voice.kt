package n7.bondcast.voice

/** Дольше голос не говорит: остальное обрезано. */
public const val MAX_SPEECH_MS: Long = 30_000

/** Читает чужой текст вслух. Мат и ссылки из него уже убраны. */
public fun interface Voice {
    /**
     * Готовит звук «имя: текст»; играет его тот, кто просил. Может занять несколько секунд. Не бросает, кроме отмены.
     *
     * @param name может быть пустым, до ста знаков. @param text до пятисот.
     * @return PCM s16le, моно, 48 кГц, громкость как у мемов; null — читать нечего или нечем.
     */
    public suspend fun say(name: String, text: String): ByteArray?
}
