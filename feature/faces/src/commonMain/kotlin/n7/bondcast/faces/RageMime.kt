package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Гримаса одного лица в этот миг; длины — в высотах лица, y вниз от середины рта. */
internal class RageMime {

    /** Во сколько раз рот шире настоящего. */
    var width = 1.0
        private set

    // верхняя и нижняя губа посередине и насколько просвет округлый
    var up = 0.0
        private set
    var low = 0.0
        private set
    var round = 1.0
        private set

    // губы завёрнуты внутрь, уголки вниз
    var rollUp = 0.0
        private set
    var rollLow = 0.0
        private set
    var corners = 0.0
        private set

    var puffLeft = 0.0
        private set
    var puffRight = 0.0
        private set
    var jaw = 0.0
        private set
    var chin = 0.0
        private set

    /** Внутри рта видно глотку и зубы. */
    var cave = 0.0
        private set

    /** Линия сжатых губ. */
    var seam = 0.0
        private set

    var brow = 0.0
        private set
    var squint = 0.0
        private set
    var flare = 0.0
        private set
    var wrinkles = 0.0
        private set

    // дрожь и рост головы
    var shiftX = 0.0
        private set
    var shiftY = 0.0
        private set
    var turn = 0.0
        private set
    var growX = 0.0
        private set
    var growY = 0.0
        private set

    fun act(f: RageFace, mood: RageMood) {
        val t = mood.t
        seam = mix(f.lipUp, f.lipLow, .4)
        press(f, t)
        grit(f, mood)
        hold(f, mood.hold)
        roar(f, mood)
        if (t > RageTimeline.SHUT) relax(f, mood)
        shiver(f, mood)
        val shout = min(mood.roar, 1.0)
        brow = mood.angry * (.80 + .20 * mood.beat) + .35 * mood.hold + .25 * shout
        val eyes = clamp(((f.eyeUp[0] + f.eyeDown[0]) / f.eyeWidth[0] + (f.eyeUp[1] + f.eyeDown[1]) / f.eyeWidth[1]) * 1.25, .4, 1.5)
        squint = (eyes * mood.grown + .20 * mood.steam + .70 * mood.hold) *
            (1 - smooth(RageTimeline.CALM - .1, RageTimeline.CALM + .06, t)) - mood.wideEyes
        flare = mood.angry * (.45 + .75 * mood.steam)
        wrinkles = mood.angry * (.7 + .3 * mood.steam) + .3 * shout
        val quiet = 1 - smooth(RageTimeline.ROAR, RageTimeline.CALM, t)
        growX = .05 * smooth(.5, 1.15, t) * quiet + .045 * mood.hold + .05 * mood.steam -
            .05 * tail(t - (RageTimeline.ROAR + .03), 24.0, 8.0) * smooth(RageTimeline.ROAR, RageTimeline.ROAR + .03, t)
        growY = .02 * mood.grown * quiet - .055 * mood.hold + .04 * mood.steam + .07 * min(mood.roar, 1.2) +
            .04 * ring(t - RageTimeline.CALM, 24.0, 8.0)
    }

    /** На сколько поднять картинку у уголков, чтобы они встали на [depth] ниже губ. */
    private fun fall(f: RageFace, depth: Double) = seam + depth - (f.cornerLeft + f.cornerRight) / 2

    /** Губы сжаты, уголки вниз. */
    private fun press(f: RageFace, t: Double) {
        val k = smooth(.06, .40, t)
        up = mix(f.lipUp, seam, k)
        low = mix(f.lipLow, seam + .002, k)
        width = mix(1.0, .90, k)
        round = 1.0
        corners = fall(f, .017) * k
        rollUp = .008 * k
        rollLow = .010 * k
        chin = k
        jaw = k * (.7 + .3 * sin(t * 21))
        puffLeft = .35 * smooth(.6, 1.15, t)
        puffRight = puffLeft
        cave = 0.0
    }

    /** Оскал, пока идёт пар: зубы сжаты, в щёках давление. */
    private fun grit(f: RageFace, mood: RageMood) {
        val from = RageTimeline.JETS[0]
        val grit = smooth(from - .05, from + .06, mood.t) * (1 - smooth(RageTimeline.HOLD - .04, RageTimeline.HOLD + .06, mood.t))
        if (grit <= 0) return
        val g = grit * (.86 + .14 * min(mood.steam, 1.0))
        cave = max(cave, smooth(0.0, .25, grit))
        up = mix(up, seam - .046, g)
        low = mix(low, seam + .056, g)
        width = mix(width, max(1.32, .150 / f.lipHalf), g)
        round = mix(round, .40, g)
        corners = mix(corners, fall(f, .010), g)
        rollUp *= 1 - g
        rollLow *= 1 - g
        puff(.55 * mood.steam)
        chin *= 1 - g * .6
    }

    private fun puff(more: Double) {
        puffLeft += more
        puffRight += more
    }

    /** Рот снова закрыт, щёки как шары. */
    private fun hold(f: RageFace, k: Double) {
        if (k <= 0) return
        puff(k * 2.0)
        width = mix(width, .74, k)
        up = mix(up, seam, k)
        low = mix(low, seam + .004, k)
        corners = mix(corners, fall(f, .012), k)
        chin = max(chin, k)
    }

    private fun roar(f: RageFace, mood: RageMood) {
        if (mood.roar <= 0) return
        val o = min(mood.roar, 1.2)
        val whole = clamp(o, 0.0, 1.0)
        cave = max(cave, smooth(0.0, .15, mood.roar))
        up = mix(up, seam - .088, o)
        low = mix(low, seam + .225 + .010 * sin(mood.t * 61) * mood.fire, o)
        width = mix(width, max(1.22, .140 / f.lipHalf), o)
        round = mix(1.0, .50, whole)
        corners = mix(corners, fall(f, .030), o)
        chin *= 1 - whole
        rollUp = 0.0
        rollLow = 0.0
        jaw = 0.0
    }

    /** Тишина: маленький круглый рот выпускает колечко, потом всё становится своим. */
    private fun relax(f: RageFace, mood: RageMood) {
        val t = mood.t
        val ring = RageTimeline.RING
        val s = smooth(RageTimeline.SHUT - .02, RageTimeline.CALM, t)
        chin *= 1 - s
        jaw *= 1 - s
        puffLeft *= 1 - s
        puffRight *= 1 - s
        if (mood.roar <= 0) {
            up = seam
            low = seam + .003
        }
        corners = mix(corners, fall(f, .002), s) * (1 - smooth(ring + .40, RageTimeline.LENGTH_S - .1, t))
        val o = bump(t, ring - .14, ring - .02, ring + .22, ring + .40)
        puff(.9 * bump(t, ring - .24, ring - .13, ring - .07, ring))
        width = mix(mix(width, .92, s), min(.050 / f.lipHalf, .55), o)
        up = mix(up, seam - .020, o)
        low = mix(low, seam + .030, o)
        round = mix(1.0, .62, o)
        cave = max(cave, smooth(.02, .3, o))
        rollLow += .004 * o
        if (t <= ring + .40) return
        val b = smooth(RageTimeline.CLEAN - .1, RageTimeline.LENGTH_S - .08, t)
        up = mix(seam, f.lipUp, b)
        low = mix(seam + .003, f.lipLow, b)
        width = mix(width, 1.0, b)
        rollUp *= 1 - b
        rollLow *= 1 - b
        cave = 0.0
    }

    private fun shiver(f: RageFace, mood: RageMood) {
        val t = mood.t
        val jets = RageTimeline.JETS
        val phase = f.seed * 1.7
        shiftX = mood.tremble * (sin(t * 151 + phase) + .6 * sin(t * 97))
        shiftY = mood.tremble * (sin(t * 133 + 2 + phase) + .5 * sin(t * 83)) + .020 * mood.hold - .030 * ring(t - RageTimeline.ROAR, 26.0, 8.0) -
            .018 * ring(t - jets[0], 26.0, 9.0) - .016 * ring(t - jets[2], 26.0, 9.0) - .020 * ring(t - jets[4], 26.0, 9.0) -
            .012 * ring(t - RageTimeline.CALM, 22.0, 8.0)
        turn = mood.tremble * 1.2 * sin(t * 71 + phase)
    }
}
