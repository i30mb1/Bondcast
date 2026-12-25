package n7.bondcast.faces

/** Вид эффекта, нарисованного шейдером. @param id как его называет панель. */
public enum class FaceLook(public val id: String) {
    VOMIT("vomit"),
    RAINBOW("rainbow"),
    HOLE("hole"),
    GUM("gum"),
    MIDAS("midas"),
    CRAZY("crazy"),
    RAGE("rage"),
    CRY("cry"),
    TIPSY("tipsy"),
}

/** Играет эффекты на лицах в кадре камеры. */
public interface FacePlayer {
    /**
     * Играет до конца; отмена убирает эффект со следующего кадра. Прежний, если ещё шёл, сразу сменится.
     *
     * @param onStarted лицо нашлось, эффект пошёл.
     * @throws NoFaceException лица так и не было. @throws NoEffectException телефон не умеет. В эфире тогда ничего не изменилось.
     */
    public suspend fun play(look: FaceLook, target: FaceTarget, onStarted: () -> Unit = {})
}

/**
 * То же для мема: вид назвала панель. Отсюда мем получают обе платформы, а сами мемы о шейдерах не знают.
 *
 * @param everyone у всех в кадре, а не у самого крупного лица. @throws IllegalArgumentException вида не знаем: панель новее приложения.
 */
public suspend fun FacePlayer.play(look: String, everyone: Boolean, onStarted: () -> Unit) {
    val known = requireNotNull(FaceLook.entries.find { it.id == look }) { "вид «$look» ещё не умеем" }
    play(known, if (everyone) FaceTarget.ALL else FaceTarget.MAIN, onStarted)
}
