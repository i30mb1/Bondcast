package n7.bondcast.memes

/**
 * Эффект на лицах вместо картинки.
 *
 * @param look имя вида, как его назвала панель.
 * @param everyone у всех в кадре, а не у самого крупного лица.
 * @param parts имена частей, из которых стример собрал вид; null — не выбирал.
 */
public data class FaceMeme(val look: String, val everyone: Boolean, val parts: List<String>? = null)

/** Кто рисует [FaceMeme] в кадре. */
public fun interface FaceStage {
    /**
     * Играет до конца; отмена убирает.
     *
     * @param onStarted лицо нашлось, эффект пошёл. @throws Exception лица нет или такого вида не знаем: в эфире ничего не изменилось.
     */
    public suspend fun play(meme: FaceMeme, onStarted: () -> Unit)

    public companion object {
        /** Сколько ждать сверх длительности самого мема: сборку эффекта при первом показе и лицо. */
        internal const val SEARCH_MS = 6_500L
    }
}
