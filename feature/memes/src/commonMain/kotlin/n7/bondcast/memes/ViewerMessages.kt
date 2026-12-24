package n7.bondcast.memes

/** Показывает и читает то, что зритель написал к заказу. Карточка и голос — у донатов, мемы о них не знают. */
public interface ViewerMessages {
    /** null — читать нечего: текста нет, или после чистки ничего не осталось. */
    public fun of(userName: String, text: String): ViewerMessage?

    /** Для пробы на телефоне. */
    public suspend fun sample(): ViewerMessage
}

/** Одно сообщение. Ненужное обязательно закрыть. */
public interface ViewerMessage {
    /** Сколько продлится, насколько это известно сейчас: длину речи узнаём только по ходу. */
    public val durationMs: Long

    /** Зритель сообщение увидел или услышал. */
    public val isDelivered: Boolean

    /** Начать готовить голос. */
    public fun prepare()

    /**
     * Показывает и читает до конца; отмена обрывает.
     *
     * @param withCard false — картинки в эфире нет. @param withChime сначала перезвон. @throws Exception зритель ничего не получил.
     */
    public suspend fun play(volume: Float, withCard: Boolean, withChime: Boolean)

    public fun close()
}
