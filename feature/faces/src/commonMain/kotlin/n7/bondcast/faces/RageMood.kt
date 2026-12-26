package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.sin

/** Что в этот миг у всех лиц одинаково: зависит только от времени показа. @param parts что выбрал стример. */
internal class RageMood(parts: Set<LookPart> = FaceLook.RAGE.usualParts) {

    val hasSteam = LookPart.STEAM in parts
    val hasFire = LookPart.FIRE in parts
    val hasHorns = LookPart.HORNS in parts

    var t = 0.0
        private set

    /** Сила пара. Без него лицо играет то же, но ничего не валит. */
    var steam = 0.0
        private set

    /** Рот сжат, щёки как шары. */
    var hold = 0.0
        private set
    var roar = 0.0
        private set
    var fire = 0.0
        private set

    /** Дрожащее пламя: им светим вокруг. */
    var flame = 0.0
        private set

    /** Злость набралась. */
    var grown = 0.0
        private set
    var angry = 0.0
        private set
    var tremble = 0.0
        private set

    /** Удар сердца, 0..1. */
    var beat = 0.0
        private set

    /** Верх красного столбика в осях лица и сколько в нём крови. */
    var column = 0.0
        private set
    var blood = 0.0
        private set
    var vein = 0.0
        private set

    /** Невинные брови в конце. */
    var innocent = 0.0
        private set

    /** Насколько при этом распахнуты глаза. */
    var wideEyes = 0.0
        private set
    var blink = 0.0
        private set

    fun at(t: Double) {
        this.t = t
        steam = RageTimeline.steam(t)
        hold = bump(t, RageTimeline.HOLD - .02, RageTimeline.ROAR - .10, RageTimeline.ROAR - .02, RageTimeline.ROAR + .03)
        roar = RageTimeline.roar(t)
        fire = fire(t)
        flame = fire * (.85 + .15 * sin(t * 57) + .10 * sin(t * 91))
        grown = smooth(.05, RageTimeline.FULL, t)
        angry = grown * (1 - smooth(RageTimeline.SHUT - .05, RageTimeline.CALM, t))
        tremble = (.0022 * smooth(.25, RageTimeline.FULL, t) + .0035 * steam + .0045 * hold) *
            (1 - smooth(RageTimeline.ROAR, RageTimeline.ROAR + .05, t)) + .006 * fire
        beat = max(0.0, sin(t * 9.5)).let { it * it * it }
        val risen = RageTimeline.step(.02, RageTimeline.FULL, t)
        column = mix(.95, -.86, smooth(0.0, 1.0, risen) * .55 + .45 * risen)
        blood = (1 - .75 * smooth(RageTimeline.ROAR + .2, RageTimeline.CALM, t)) * (1 - smooth(RageTimeline.FALL, RageTimeline.CLEAN, t))
        vein = smooth(.55, 1.0, t) * (1 - smooth(RageTimeline.SHUT, RageTimeline.CALM + .1, t)) * (.75 + .35 * beat)
        val end = 1 - smooth(RageTimeline.CLEAN, RageTimeline.LENGTH_S - .06, t)
        val wonder = RageTimeline.step(RageTimeline.BLINK + .14, RageTimeline.BLINK + .34, t)
        innocent = overshoot(wonder, 2.4) * end
        wideEyes = .22 * overshoot(wonder, 1.9) * end
        val first = RageTimeline.BLINK
        blink = bump(t, first - .06, first, first + .03, first + .10) + bump(t, first + .76, first + .82, first + .85, first + .93)
    }

    /** @return ноль, если огня не выбрали. */
    fun fire(t: Double): Double = if (hasFire) RageTimeline.fire(t) else 0.0

    /** Насколько вылезли рога; ноль — их нет. */
    val horns: Double get() = if (hasHorns) RageHorns.size(t) else 0.0

    /** Дрожь кадра, доля его короткой стороны. */
    val shake: Double get() = .0022 * steam + .0060 * fire + .0045 * max(0.0, tail(t - RageTimeline.ROAR, 40.0, 6.0))

    /** Кадр наезжает перед рыком. */
    val zoom: Double
        get() = .012 * steam +
            .035 * smooth(RageTimeline.ROAR - .22, RageTimeline.ROAR, t) * (1 - smooth(RageTimeline.ROAR + .1, RageTimeline.CALM, t))

    /** Огонь виден в глотке. */
    val throat: Double
        get() {
            if (!hasFire) return 0.0
            val soon = .35 * bump(t, RageTimeline.ROAR + .04, RageTimeline.FIRE, RageTimeline.FIRE + .02, RageTimeline.FIRE + .1)
            val now = bump(t, RageTimeline.FIRE - .06, RageTimeline.FIRE + .05, RageTimeline.SHUT - .15, RageTimeline.SHUT)
            return (soon + now) * (.6 + .5 * flame)
        }

    val soot: Double
        get() = if (!hasFire) 0.0
        else smooth(RageTimeline.FIRE + .10, RageTimeline.FIRE + .5, t) * (1 - smooth(RageTimeline.CLEAN, RageTimeline.CLEAN + .1, t))

    /** До какой высоты копоть уже осыпалась. */
    val fallen: Double get() = if (t < RageTimeline.FALL) -9.0 else mix(-.95, .75, RageTimeline.step(RageTimeline.FALL, RageTimeline.CLEAN, t))

    /** Горячий воздух над головой. */
    val warmth: Double get() = smooth(.35, 1.1, t) * (1 - smooth(RageTimeline.ROAR + .5, RageTimeline.CALM, t))
}
