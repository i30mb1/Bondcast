package n7.bondcast.faces

import n7.bondcast.faces.TipsyTimeline.BLOW
import n7.bondcast.faces.TipsyTimeline.LAND
import n7.bondcast.faces.TipsyTimeline.LENGTH_S
import n7.bondcast.faces.TipsyTimeline.POP
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Что слетает с лица: хлопья пены, пузыри, брызги. Где хлопок сейчас — формула от его возраста, между кадрами ничего не копится. */
internal class TipsyFlecks(private val face: TipsyFace) {

    private val all = Array(COUNT) { Fleck() }
    private var count = 0
    private var dice = 0

    // куда попала точка лица, когда голова качнулась
    private var movedX = 0.0
    private var movedY = 0.0

    // где хлопок, во сколько раз он ближе и на сколько подлетел к зрителю
    private var x = 0.0
    private var y = 0.0
    private var scale = 1.0
    private var depth = 0.0

    fun forget() {
        count = 0
    }

    fun shuffle(seed: Int) {
        dice = seed * 131 + 7
    }

    private fun random() = hash(dice++, 77)

    // ---------- вылет

    /** Всё, что вылетает между этими мигами. */
    fun launch(before: Double, now: Double) {
        if (hits(face.hiccup + .025, before, now)) blow(face.hiccup + .025, 9, FOAM, .75, big = 1)
        if (hits(face.secondHiccup + .025, before, now)) blow(face.secondHiccup + .025, 12, FOAM, .9, big = 2)
        if (hits(BLOW + .02, before, now)) {
            blow(BLOW + .02, 34, FOAM, 2.7, big = 6)
            blow(BLOW + .03, 14, BUBBLE, 1.5, big = 0)
        }
        if (hits(POP, before, now)) pop()
    }

    /** С усов. @param big сколько первых крупные. */
    private fun blow(t: Double, amount: Int, kind: Int, power: Double, big: Int) {
        val isHiccup = kind == FOAM && amount < 20
        for (i in 0 until amount) {
            if (count == COUNT) return
            val w = random()
            // икнул — летит с концов усов: из-под носа было бы похоже на насморк
            val ends = if (isHiccup) .22 else .5
            val u = if (w < .5) w * 2 * ends else 1 - (1 - w) * 2 * ends
            val at = min(TipsyFoam.COUNT - 1, floor(u * TipsyFoam.COUNT).toInt()) * 2
            val line = face.foam.line
            move(face.foam.left + u * face.foam.width, line[at] - line[at + 1] * (.1 + .8 * random()))
            val a = random()
            val b = random()
            val c = random()
            val isBubble = kind == BUBBLE
            with(all[count++]) {
                this.kind = kind
                from = t + (if (isBubble) .05 else .03) * c
                x = movedX
                y = movedY
                centerX = face.landmarks[FaceMesh.NOSE_BASE * 3]
                centerY = face.landmarks[FaceMesh.NOSE_BASE * 3 + 1]
                size = face.size
                speedX = (u * 2 - 1 + (b - .5) * if (isHiccup) .3 else .9) * power * .8
                speedY = (-.55 - .9 * random()) * power * if (isBubble) .9 else .75
                speedZ = (.55 + 1.5 * b) * power * .8
                radius = if (isBubble) mix(.012, .034, a * a) else if (i < big) mix(.016, .030, a) else mix(.004, .013, a * a)
                seed = random()
                life = if (isBubble) .30 + .40 * c else 2.0
                drag = if (isBubble) 4.5 else 2.4
                weight = if (isBubble) -.5 else 2.9
                light = .85 + .3 * c
            }
        }
    }

    /** Брызги лопнувшего пузыря. */
    private fun pop() {
        move(face.across(NOSE), face.down(NOSE))
        for (i in 0 until DROPS) {
            if (count == COUNT) return
            val turn = i / 12.0 * 6.283 + random()
            val v = .5 + .5 * random()
            with(all[count++]) {
                kind = DROP
                from = POP
                x = movedX + cos(turn) * .05 * face.size
                y = movedY + sin(turn) * .05 * face.size
                centerX = movedX
                centerY = movedY
                size = face.size
                speedX = cos(turn) * v
                speedY = sin(turn) * v - .2
                speedZ = .2
                radius = .0035 + .003 * random()
                seed = random()
                life = .20
                drag = 5.0
                weight = 2.0
                light = 1.2
            }
        }
    }

    /** Точка лица вместе с нарисованным качанием головы — в [movedX] и [movedY]. */
    private fun move(across: Double, down: Double) {
        val sway = face.sway
        val fromX = face.landmarks[FaceMesh.NOSE_BASE * 3]
        val fromY = face.landmarks[FaceMesh.NOSE_BASE * 3 + 1]
        val dx = (face.screenX(across, down) - fromX) / face.size
        val dy = (face.screenY(across, down) - fromY) / face.size
        val a = (dx * face.axisX + dy * face.axisY) * (1 + sway.wide)
        val b = (dy * face.axisX - dx * face.axisY - NECK) * (1 + sway.tall)
        val c = cos(sway.roll)
        val s = sin(sway.roll)
        val u = c * a - s * b + sway.x
        val v = s * a + c * b + NECK + sway.y
        movedX = fromX + (u * face.axisX - v * face.axisY) * face.size
        movedY = fromY + (u * face.axisY + v * face.axisX) * face.size
    }

    // ---------- кадр

    /** Всё, что сейчас в воздухе, — в [stream] для [TipsyShaders.FLECK_VERTEX]. */
    fun fill(stream: VertexStream, t: Double, width: Int, height: Int) {
        val fade = (1 - smooth(LENGTH_S - .12, LENGTH_S - .02, t)) * face.shown
        for (i in 0 until count) {
            val f = all[i]
            val age = t - f.from
            if (age <= 0 || age > f.life) continue
            f.fly(max(age - .012, 0.0))
            val wasX = x
            val wasY = y
            f.fly(age)
            if (x < -AWAY || x > width + AWAY || y > height + AWAY) continue
            val isFoam = f.kind == FOAM
            val smear = if (isFoam) .42 else .06
            stream.add(
                x, y, (x - wasX) * smear, (y - wasY) * smear, f.radius * f.size * scale, f.kind, f.seed,
                if (isFoam) fade else fade * (1 - smooth(f.life * .7, f.life, age)), clamp((depth - .35) * 1.1, 0.0, .5), f.light,
            )
        }
        if (t > BLOW + .06 && t < POP + RING_S) addLast(stream, t, fade)
    }

    private fun Fleck.fly(age: Double) {
        val far = (1 - exp(-drag * age)) / drag
        depth = min(speedZ * far, .80)
        scale = 1 / (1 - depth)
        this@TipsyFlecks.x = centerX + (x + speedX * far * size - centerX) * scale
        this@TipsyFlecks.y = centerY + (y + (speedY * far + .5 * weight * age * age) * size - centerY) * scale
    }

    /** Последний пузырь летит изо рта на нос, садится и лопается. */
    private fun addLast(stream: VertexStream, t: Double, fade: Double) {
        val h = clamp((t - BLOW - .06) / (LAND - BLOW - .06), 0.0, 1.0)
        val e = h * h * (3 - 2 * h)
        val r = .080 * face.size * smooth(-.15, .75, h) * (1 + .3 * smooth(POP - .10, POP, t))
        move(face.across(FaceMesh.LIP_TOP), (face.down(FaceMesh.LIP_TOP) + face.down(FaceMesh.LIP_BOTTOM)) / 2)
        val mouthX = movedX
        val mouthY = movedY
        move(face.across(NOSE), face.down(NOSE) - .012)
        val x = mix(mouthX, movedX, e) + sin(h * 3.14) * .16 * face.size * face.way
        val y = mix(mouthY, movedY - r * .30, e) - sin(h * 3.14) * .10 * face.size
        if (t < POP) stream.add(x, y, 0.0, 0.0, r * (1 + .038 * ring(t - LAND, 28.0, 7.0)), BUBBLE, .37, fade, 0.0, 1 + t)
        else stream.add(x, y, 0.0, 0.0, r * (1 + 7 * (t - POP)), RING, .3, fade * (1 - (t - POP) / RING_S), 0.0, 1.0)
    }

    private fun VertexStream.add(
        x: Double, y: Double, smearX: Double, smearY: Double, radius: Double, kind: Int, seed: Double, opacity: Double, soft: Double, light: Double,
    ) {
        if (isFull || opacity <= 0) return
        val o = next()
        data.raw.put(x, y, smearX, smearY, at = o)
        data.raw.put(max(radius, .8), kind.toDouble(), seed, opacity, at = o + 4)
        data.raw.put(soft, light, face.size, face.slot.toDouble(), at = o + 8)
    }

    private class Fleck {
        var kind = FOAM

        /** С какой секунды летит и сколько живёт. */
        var from = 0.0
        var life = 0.0

        // откуда, в точках картинки; к зрителю летит от середины лица
        var x = 0.0
        var y = 0.0
        var centerX = 0.0
        var centerY = 0.0

        /** Высота лица: в ней скорости и радиус. */
        var size = 1.0
        var speedX = 0.0
        var speedY = 0.0
        var speedZ = 0.0
        var radius = 0.0
        var seed = 0.0
        var drag = 1.0
        var weight = 0.0
        var light = 1.0
    }

    companion object {
        const val FOAM = 0
        const val BUBBLE = 1

        /** Ободок на месте лопнувшего. */
        const val RING = 2
        const val DROP = 3

        /** Насколько шея ниже середины головы: вокруг неё голова и клонится. */
        const val NECK = .45
        private const val NOSE = 4
        private const val DROPS = 12
        private const val RING_S = .09

        /** Дальше за край кадра, в точках, уже не видно. */
        private const val AWAY = 200

        /** За показ: два раза икнул, сдул, лопнул. */
        private const val COUNT = 9 + 12 + 34 + 14 + DROPS

        /** Полосок на лицо: ещё последний пузырь. */
        const val STRIPS = COUNT + 1
        val PARTS = listOf(4, 4, 4)
    }
}
