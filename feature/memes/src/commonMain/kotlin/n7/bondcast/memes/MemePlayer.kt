package n7.bondcast.memes

import n7.bondcast.settings.MemePlace

/** Показывает и играет мемы. Методы не ждут: загрузка и распаковка идут в своих потоках. */
internal interface MemePlayer {
    /** Скоро будут мемы: держать динамик открытым, чтобы следующий начался сразу. */
    fun keepReady(on: Boolean)

    /** Сразу начинает загрузку. Готовый мем обязательно закрыть, даже если он не понадобился. */
    fun prepare(meme: Meme): PreparedMeme

    /** Где в кадре показывать мемы; действует и на тот, что уже играет. */
    fun place(at: MemePlace)

    /** Первый кадр картинки, WebP. null — картинки нет или она не читается. */
    suspend fun firstFrame(meme: Meme): ByteArray?
}

internal interface PreparedMeme {
    /** Играет до конца; отмена обрывает. @throws Exception нет ни звука, ни картинки. */
    suspend fun play(volume: Float)

    val timings: MemeTimings

    /** Можно и дважды. */
    fun close()
}

/** Сколько прошло от решения «играть» до первого звука и до первого кадра в эфире, мс; null — их не было. */
internal data class MemeTimings(val soundMs: Long? = null, val pictureMs: Long? = null)

/** Динамик телефона. */
internal interface MemeSpeaker {
    fun keepOpen(on: Boolean)

    /** Играет [sound] до конца и ведёт [clock] по звуку. @throws Exception динамик не играет. */
    suspend fun play(sound: WavSound, volume: Float, clock: MemeClock)
}
