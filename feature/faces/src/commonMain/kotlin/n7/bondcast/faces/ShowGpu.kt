package n7.bondcast.faces

/**
 * Что платформа даёт показу ([FaceShows]). Android — `GlShowGpu`.
 *
 * Свой у каждого «дома» — контекста GL на Android. Где видеопамять общая на всё приложение, дом один. Зовут с потока, который рисует кадр.
 *
 * За кадр с эффектом, по порядку: [shoot] → [begin] → [FrameSlots.put] → [FrameSlots.picture] → проходы [FaceArt] или [copy] → [end].
 * Пока эффект собирается и ищется лицо — [shoot], часть сборки ([FrameSlots.make], [ArtGpu.portion]) и [copy], без [begin] и [end].
 */
internal interface ShowGpu {

    val slots: FrameSlots
    val pace: GpuPace

    /**
     * Снять кадр камеры для модели и отдать в [FaceModel.offer]; размер — [ModelSize]. Кадр ещё чистый: снимать сразу, до возврата, иначе
     * модель увидит лицо уже под эффектом. Разбор — в потоке модели, ждать его нельзя.
     */
    fun shoot(frame: ArtFrame)

    /** Новый эффект с пустым [ArtGpu]. Бросать не должен: чего нет, выяснит [FaceArt.prepare]. */
    fun art(look: FaceLook, isLight: Boolean): FaceArt

    /** Кадр с эффектом начался. Прошлый мог оборваться ошибкой, без [end]: его недоделанное выбросить. */
    fun begin()

    /**
     * Кадр нарисован: отдать чипу. Вернуться можно, только когда кадром уже можно пользоваться дальше: где следующий читает его
     * процессором, — дождаться чипа.
     *
     * @throws Throwable кадр не вышел. Показ кончится, а на его месте [copy] чистого кадра камеры: до конца работы [ArtFrame.output] не трогать
     * или суметь перекрыть.
     */
    fun end()

    /**
     * Кадр как есть, целиком и точка в точку, без пересчёта цвета. [ArtFrame.picture] — кадр камеры или придержанный. Рисуем прямо в кадр
     * камеры — для него самого делать нечего. Бывает и внутри [begin]…[end], и сам по себе.
     */
    fun copy(frame: ArtFrame)

    /** Дом исчезает: отпустить всё, кроме эффектов — их показ отпустил сам. */
    fun release()
}

/**
 * Места для придержанных кадров; какое чьё, решает [HeldFrames]. Кадр камеры держать нельзя, их у неё считанные, поэтому здесь копии.
 * Хранить можно как удобно, и в YUV тоже.
 */
internal interface FrameSlots {

    /** Завести место, каждое отдельно: все сразу камера заметит. После [release] — снова с нуля. */
    fun make(slot: Int, width: Int, height: Int)

    /** Скопировать кадр камеры. @param picture [ArtFrame.picture], с которой пришёл кадр. */
    fun put(slot: Int, picture: ArtTexture)

    /** Готовое для шейдера, см. [ArtFrame], и для [ShowGpu.copy]. */
    fun picture(slot: Int): ArtTexture

    fun release()
}

/**
 * Дорисован ли прошлый кадр с эффектом к приходу следующего. Время процессора показ меряет сам, вместе с [ShowGpu.end]: если чипа там
 * дожидаются, всё уже учтено и хватит [NoPace].
 */
internal interface GpuPace {

    /** Ещё рисует. */
    val isBehind: Boolean

    /** Кадр отдан видеочипу. */
    fun mark()

    /** Кадра с эффектом не было. */
    fun forget()
}

/** Чипа дожидаются в [ShowGpu.end]. */
internal object NoPace : GpuPace {
    override val isBehind: Boolean get() = false
    override fun mark() = Unit
    override fun forget() = Unit
}
