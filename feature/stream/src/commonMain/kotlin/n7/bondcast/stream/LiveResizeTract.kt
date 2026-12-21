package n7.bondcast.stream

/** Размер кадра, который уходит в эфир. */
public data class VideoSize(val width: Int, val height: Int) {
    override fun toString(): String = "${width}x$height"
}

/**
 * Движок, который умеет менять размер кадра посреди эфира: соединение SRT/SRTLA, звук и номер дорожки этого не замечают, первый
 * кадр нового размера — ключевой, с новым описанием потока. Нужен лестнице разрешений, см. [VideoLadder].
 */
public fun interface LiveResizeTract {

    /**
     * Перейти на кадр высотой [height] той же формы; полная высота и больше — обратно к полному кадру. Ждёт стыка, но не
     * дольше пары секунд. @return кадр, который теперь уходит в эфир; null — смена не вышла, идёт прежний.
     */
    public suspend fun resize(height: Int): VideoSize?
}
