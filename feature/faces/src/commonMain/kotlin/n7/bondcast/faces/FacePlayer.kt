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

/** Часть вида, которую стример включает и выключает сам. @param id как её называет панель. @param isUsual есть, пока стример не выбирал. */
public enum class LookPart(public val id: String, public val look: FaceLook, public val isUsual: Boolean) {
    STEAM("steam", FaceLook.RAGE, isUsual = true),
    FIRE("fire", FaceLook.RAGE, isUsual = true),
    HORNS("horns", FaceLook.RAGE, isUsual = false),
}

/** Из чего вид собран, если стример не выбирал. */
public val FaceLook.usualParts: Set<LookPart> get() = LookPart.entries.filter { it.look == this && it.isUsual }.toSet()

/** Играет эффекты на лицах в кадре камеры. */
public interface FacePlayer {
    /**
     * Играет до конца; отмена убирает эффект со следующего кадра. Прежний, если ещё шёл, сразу сменится.
     *
     * @param parts из чего собрать вид; чужие части ничего не меняют.
     * @param onStarted лицо нашлось, эффект пошёл.
     * @throws NoFaceException лица так и не было. @throws NoEffectException телефон не умеет. В эфире тогда ничего не изменилось.
     */
    public suspend fun play(look: FaceLook, target: FaceTarget, parts: Set<LookPart> = look.usualParts, onStarted: () -> Unit = {})
}

/**
 * То же для мема: вид назвала панель. Отсюда мем получают обе платформы, а сами мемы о шейдерах не знают.
 *
 * @param everyone у всех в кадре, а не у самого крупного лица.
 * @param parts имена выбранных частей; null — стример не выбирал. Незнакомую пропускаем: без неё эффект всё равно хорош. @throws IllegalArgumentException вида не знаем: панель новее приложения.
 */
public suspend fun FacePlayer.play(look: String, everyone: Boolean, parts: Collection<String>? = null, onStarted: () -> Unit) {
    val known = requireNotNull(FaceLook.entries.find { it.id == look }) { "вид «$look» ещё не умеем" }
    val chosen = parts?.let { LookPart.entries.filter { part -> part.look == known && part.id in it }.toSet() } ?: known.usualParts
    play(known, if (everyone) FaceTarget.ALL else FaceTarget.MAIN, chosen, onStarted)
}
