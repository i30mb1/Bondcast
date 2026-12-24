package n7.bondcast.faces

import n7.bondcast.overlay.argb

/** У кого на лице играет эффект. */
public enum class FaceTarget {
    /** Самое крупное лицо в кадре. */
    MAIN,
    ALL,
}

/**
 * Эффект — это данные, а не код: набор слоёв, из которых складывается что угодно, от рвоты до лазеров из глаз. Новый эффект —
 * новая строчка в [FaceEffects], и он сразу есть на Android и на iPhone.
 *
 * Размеры — в полуширинах головы, время — в долях [seconds].
 */
public class FaceEffect(
    public val id: String,
    public val title: String,
    public val seconds: Float,
    public val layers: List<FaceLayer>,
)

/** Место на лице. [across] и [down] — сдвиг вдоль лица: наклонил голову, и место наклонилось с ней. */
public class Spot(public val at: SpotAt, public val across: Float = 0f, public val down: Float = 0f)

public enum class SpotAt { MOUTH, EYE_LEFT, EYE_RIGHT, EYES, NOSE, FOREHEAD, CHIN, FACE }

/** Из чего льётся. Полосатому [stripes] задают цвета полос, [light] и [dark] тогда не нужны. */
public class Ink(
    public val light: Int = 0,
    public val dark: Int = 0,
    public val stripes: List<Int> = emptyList(),
    public val isFire: Boolean = false,
    public val opacity: Float = .965f,
)

public enum class Aim {
    /** Вниз, куда смотрит подбородок. */
    DOWN,

    /** Туда, куда повёрнуто лицо; в камеру — вниз и в стороны. */
    FACING,
    UP,
}

public sealed interface FaceLayer {

    /** Струя жидкости или огня. */
    public class Pour(
        public val from: List<Spot>,
        public val ink: Ink,
        public val phases: List<ClosedFloatingPointRange<Float>>,
        /** Ширина струи у выхода. */
        public val width: Float,
        /** Размер капли. */
        public val drop: Float,
        public val speed: Float,
        /** Капель в секунду. */
        public val rate: Float,
        public val gravity: Float = 11.7f,
        /** Насколько струя расходится и гуляет. */
        public val spread: Float = 1f,
        public val aim: Aim = Aim.DOWN,
        /** Сколько секунд живёт капля; к концу она тает. */
        public val life: Float = 9f,
        /** Во сколько раз капля вырастает за жизнь. */
        public val grow: Float = 1f,
    ) : FaceLayer

    /** Комки летят в камеру, шлёпаются на стекло и стекают. */
    public class Splash(
        public val from: Spot,
        public val ink: Ink,
        public val phases: List<ClosedFloatingPointRange<Float>>,
        /** Комков за фазу от одного лица. */
        public val count: Int,
    ) : FaceLayer

    /** Полупрозрачное пятно на лице: позеленел, покраснел. */
    public class Tint(
        public val at: Spot,
        public val color: Int,
        public val width: Float,
        public val height: Float,
        public val phase: ClosedFloatingPointRange<Float> = 0f..1f,
    ) : FaceLayer

    /** Нарисованный открытый рот: у молчащего человека жидкость иначе льётся из закрытых губ. */
    public class OpenMouth(public val phases: List<ClosedFloatingPointRange<Float>>) : FaceLayer

    /** Наклейка на лице. Рисуется эмодзи телефона: своих картинок и лицензий не нужно. */
    public class Sticker(
        public val emoji: String,
        public val at: Spot,
        /** Высота. */
        public val size: Float,
        public val phase: ClosedFloatingPointRange<Float> = 0f..1f,
        /** Съезжает сверху, а не появляется на месте. */
        public val dropsIn: Boolean = false,
        /** Качается, градусов. */
        public val sway: Float = 0f,
    ) : FaceLayer

    /** Фонтан наклеек. */
    public class Burst(
        public val emoji: List<String>,
        public val from: Spot,
        public val rate: Float,
        public val size: Float,
        public val speed: Float,
        public val gravity: Float,
        public val life: Float,
        public val phases: List<ClosedFloatingPointRange<Float>> = listOf(0f..1f),
        public val aim: Aim = Aim.UP,
        public val spread: Float = 1f,
    ) : FaceLayer

    /** Луч из точки туда, куда повёрнуто лицо. */
    public class Beam(
        public val from: Spot,
        public val color: Int,
        public val width: Float,
        public val phases: List<ClosedFloatingPointRange<Float>>,
    ) : FaceLayer
}

/** Каталог пробы: каждый показывает, на что способны слои. */
public object FaceEffects {

    /** Три захода из веб-прототипа: 0,9–1,7 с, 2,1–3 с и 3,4–4,3 с из пяти. */
    private val HEAVES = listOf(.18f..0.34f, .42f..0.60f, .68f..0.86f)
    private val LONG = listOf(.12f..0.9f)

    private val MOUTH = Spot(SpotAt.MOUTH)
    private val GREEN = Ink(light = argb(255, 185, 216, 90), dark = argb(255, 70, 110, 20))
    private val TEARS = Ink(light = argb(255, 150, 215, 255), dark = argb(255, 40, 110, 190), opacity = .72f)
    private val BITS = Ink(light = argb(255, 240, 150, 60), dark = argb(255, 150, 70, 20))
    private val FIRE = Ink(isFire = true)
    private val RAINBOW = Ink(
        stripes = listOf(
            argb(255, 255, 70, 80), argb(255, 255, 160, 40), argb(255, 255, 225, 60),
            argb(255, 80, 215, 100), argb(255, 60, 160, 255), argb(255, 160, 90, 255),
        ),
    )

    private fun vomit(ink: Ink) = FaceLayer.Pour(listOf(MOUTH), ink, HEAVES, width = .36f, drop = .115f, speed = 1.9f, rate = 140f)

    public val all: List<FaceEffect> = listOf(
        FaceEffect(
            "vomit", "Рвота", 5f,
            listOf(
                FaceLayer.Tint(Spot(SpotAt.FACE), argb(70, 120, 190, 60), 1.8f, 2.4f, 0f..0.95f),
                FaceLayer.OpenMouth(HEAVES), vomit(GREEN),
                FaceLayer.Pour(listOf(MOUTH), BITS, HEAVES, width = .26f, drop = .085f, speed = 2f, rate = 9f),
                FaceLayer.Splash(MOUTH, GREEN, HEAVES, 8),
            ),
        ),
        FaceEffect("rainbow", "Радуга", 5f, listOf(FaceLayer.OpenMouth(LONG), 
                FaceLayer.Pour(listOf(MOUTH), RAINBOW, LONG, width = .5f, drop = .1f, speed = 2.2f, rate = 230f, spread = .45f),
            )),
        FaceEffect(
            "fire", "Огонь дракона", 5f,
            listOf(
                FaceLayer.OpenMouth(HEAVES),
                FaceLayer.Pour(
                    listOf(MOUTH), FIRE, HEAVES, width = .2f, drop = .11f, speed = 5f, rate = 120f, gravity = -4f, spread = 1.9f,
                    aim = Aim.FACING, life = .75f, grow = 3f,
                ),
            ),
        ),
        FaceEffect(
            "tears", "Слёзы фонтаном", 5f,
            listOf(
                FaceLayer.Pour(
                    listOf(Spot(SpotAt.EYE_LEFT, across = -.1f), Spot(SpotAt.EYE_RIGHT, across = .1f)), TEARS, LONG,
                    width = .1f, drop = .062f, speed = 3.2f, rate = 130f, spread = 2.2f, aim = Aim.UP,
                ),
            ),
        ),
        FaceEffect(
            "laser", "Лазеры из глаз", 5f,
            listOf(Spot(SpotAt.EYE_LEFT), Spot(SpotAt.EYE_RIGHT)).map { FaceLayer.Beam(it, argb(255, 255, 40, 40), .2f, HEAVES) },
        ),
        FaceEffect(
            "money", "Деньги изо рта", 5f,
            listOf(
                FaceLayer.OpenMouth(LONG),
                FaceLayer.Burst(
                    listOf("💵", "💸", "💰"), MOUTH, rate = 16f, size = .7f, speed = 3.4f, gravity = 5f, life = 2.2f, phases = LONG,
                    aim = Aim.FACING, spread = 2.4f,
                ),
            ),
        ),
        FaceEffect(
            "love", "Влюбился", 5f,
            listOf(
                FaceLayer.Sticker("❤️", Spot(SpotAt.EYE_LEFT), .75f), FaceLayer.Sticker("❤️", Spot(SpotAt.EYE_RIGHT), .75f),
                FaceLayer.Burst(listOf("❤️", "💖", "😍"), Spot(SpotAt.FOREHEAD), 9f, .5f, 1.6f, -.8f, 2f, aim = Aim.UP, spread = 2.4f),
            ),
        ),
        FaceEffect("deal", "Крутые очки", 5f, listOf(FaceLayer.Sticker("🕶️", Spot(SpotAt.EYES, down = .02f), 1.75f, dropsIn = true))),
        FaceEffect(
            "clown", "Клоун", 5f,
            listOf(
                FaceLayer.Sticker("🔴", Spot(SpotAt.NOSE), .6f), FaceLayer.Sticker("🎩", Spot(SpotAt.FOREHEAD, down = -.75f), 1.9f, sway = 6f),
                FaceLayer.Burst(listOf("🎈", "🎉", "⭐"), Spot(SpotAt.FOREHEAD), 7f, .5f, 3f, 4f, 2f, spread = 2.6f),
            ),
        ),
        FaceEffect("emoji", "Смайлик вместо лица", 5f, listOf(FaceLayer.Sticker("😂", Spot(SpotAt.FACE), 3f, sway = 8f))),
    )

    public fun byId(id: String): FaceEffect? = all.firstOrNull { it.id == id }
}
