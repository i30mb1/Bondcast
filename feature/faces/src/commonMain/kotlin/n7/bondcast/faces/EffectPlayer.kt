package n7.bondcast.faces

import n7.bondcast.overlay.OverlayCanvas
import n7.bondcast.overlay.OverlayRect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Один показ эффекта: двигает капли, комки и наклейки и рисует их. Живёт на потоке рисования; размер кадра на показ один.
 *
 * Считает от времени кадра, а не от числа кадров: на 24 и на 60 к/с эффект идёт одинаково.
 */
internal class EffectPlayer(
    private val effect: FaceEffect,
    private val width: Int,
    private val height: Int,
    seed: Int = Random.nextInt(),
) {
    private val random = Random(seed)
    private val fields = LinkedHashMap<Ink, LiquidField>()
    private val drops = ArrayList<Drop>()
    private val gobs = ArrayList<Gob>()
    private val flying = ArrayList<Flying>()

    /** Сколько капель слой задолжал лицу: дробная часть переходит в следующий кадр. */
    private val owed = HashMap<Pair<FaceLayer, Int>, Float>()

    /** Какие заходы комков уже брошены. */
    private val thrown = HashSet<Triple<FaceLayer, Int, Int>>()
    private val sheet = PictureSheet()
    private var faces: List<Face> = emptyList()

    /** Секунды от начала. */
    var time = 0f; private set
    val isOver: Boolean get() = time >= effect.seconds + TAIL_S

    /** Место всего нарисованного; null — рисовать нечего. */
    var area: OverlayRect? = null; private set

    init {
        for (layer in effect.layers) {
            val ink = when (layer) {
                is FaceLayer.Pour -> layer.ink
                is FaceLayer.Splash -> layer.ink
                else -> continue
            }
            fields.getOrPut(ink) { LiquidField(ink, width, height) }
        }
    }

    fun step(seconds: Float, faces: List<Face>) {
        // эфир мог постоять: одним шагом капли проскочили бы полкадра
        val dt = seconds.coerceIn(0f, MAX_STEP_S)
        time += dt
        this.faces = faces
        if (time < effect.seconds) for (layer in effect.layers) for (face in faces) emit(layer, face, dt)
        moveDrops(dt)
        moveFlying(dt)
        fillFields()
        area = measure()
    }

    // ---------- рождение

    private fun emit(layer: FaceLayer, face: Face, dt: Float) {
        when (layer) {
            is FaceLayer.Pour -> if (layer.phases.isOn()) layer.from.forEach { pour(layer, it, face, dt / layer.from.size) }
            is FaceLayer.Splash -> layer.phases.forEachIndexed { i, phase ->
                if (now() in phase && thrown.add(Triple(layer, i, face.id))) splash(layer, face)
            }
            is FaceLayer.Burst -> if (layer.phases.isOn()) repeat(count(layer, face, layer.rate * dt)) { burst(layer, face) }
            else -> Unit
        }
    }

    private fun count(layer: FaceLayer, face: Face, wanted: Float): Int {
        val key = layer to face.id
        val total = (owed[key] ?: 0f) + wanted
        owed[key] = total - total.toInt()
        return total.toInt()
    }

    private fun pour(layer: FaceLayer.Pour, spot: Spot, face: Face, dt: Float) {
        val n = count(layer, face, layer.rate * dt)
        val r = face.radius
        val (x, y) = spot.on(face)
        val aim = layer.aim.of(face)
        // вбок от струи
        val sideX = aim.y
        val sideY = -aim.x
        repeat(n) { i ->
            if (drops.size >= MAX_DROPS) return
            val k = (i + random.nextFloat()) / n - .5f
            val push = k * 1.1f + sin(time * 9 + face.id) * .5f
            val speed = layer.speed * (.7f + random.nextFloat() * .6f)
            val back = random.nextFloat() * .06f
            drops += Drop(
                layer = layer,
                x = x + (sideX * k * layer.width - aim.x * back) * r,
                y = y + (sideY * k * layer.width - aim.y * back) * r,
                vx = (aim.x * speed + sideX * push * layer.spread) * r,
                vy = (aim.y * speed + sideY * push * layer.spread) * r,
                radius = layer.drop * (.65f + random.nextFloat() * .7f) * r,
                pull = layer.gravity * r,
                stripe = ((k + .5f) * STRIPES).toInt().coerceIn(0, STRIPES - 1),
            )
        }
    }

    private fun splash(layer: FaceLayer.Splash, face: Face) {
        // в толпе комков от каждого меньше, иначе за ними не видно эфира
        val n = max(2, layer.count / faces.size.coerceAtLeast(1))
        repeat(n) { i ->
            if (gobs.size >= MAX_GOBS) return
            gobs += Gob(layer, face.id, start = time + i * .05f, flight = .24f + random.nextFloat() * .24f)
        }
    }

    private fun burst(layer: FaceLayer.Burst, face: Face) {
        if (flying.size >= MAX_FLYING) return
        val (x, y) = layer.from.on(face)
        val aim = layer.aim.of(face)
        val r = face.radius
        val push = (random.nextFloat() - .5f) * 2 * layer.spread
        val speed = layer.speed * (.7f + random.nextFloat() * .6f)
        flying += Flying(
            layer, layer.emoji[random.nextInt(layer.emoji.size)], x, y,
            vx = (aim.x * speed + aim.y * push) * r, vy = (aim.y * speed - aim.x * push) * r,
            size = layer.size * (.7f + random.nextFloat() * .6f) * r, pull = layer.gravity * r,
            angle = random.nextFloat() * 50 - 25, turn = random.nextFloat() * 240 - 120,
        )
    }

    // ---------- движение

    private fun moveDrops(dt: Float) {
        for (drop in drops) drop.move(dt)
        drops.removeAll { it.age >= it.layer.life || it.y > height + it.radius * 2 && it.pull > 0 }
    }

    private fun moveFlying(dt: Float) {
        for (it in flying) it.move(dt)
        flying.removeAll { it.age >= it.layer.life || it.y > height + it.size && it.pull > 0 }
    }

    private fun fillFields() {
        fields.values.forEach { it.clear() }
        for (drop in drops) {
            val part = drop.age / drop.layer.life
            val size = (1 + (drop.layer.grow - 1) * part) * (1 - part * part)
            fields.getValue(drop.layer.ink).drop(drop.x, drop.y, drop.radius * 1.25f * size, drop.stripe, heat = 1 - part)
        }
        // комки высыхают к концу хвоста
        val left = ((effect.seconds + TAIL_S - time) / TAIL_S / 1.1f).coerceIn(0f, 1f)
        val wet = 1 - (1 - left) * (1 - left)
        if (wet > 0) for (gob in gobs) gob.fill(fields.getValue(gob.layer.ink), wet)
    }

    private fun measure(): OverlayRect? {
        var all: OverlayRect? = null
        fun add(rect: OverlayRect) { all = all?.union(rect) ?: rect }
        for (field in fields.values) if (!field.isEmpty) {
            val c = field.cell
            add(OverlayRect((field.left - PAD) * c, (field.top - PAD) * c, (field.right + PAD) * c, (field.bottom + PAD) * c))
        }
        for (it in flying) add(square(it.x, it.y, it.size))
        if (time < effect.seconds) for (layer in effect.layers) for (face in faces) when (layer) {
            is FaceLayer.Sticker -> layer.at.on(face).let { (x, y) -> add(square(x, y, layer.size * face.radius * if (layer.dropsIn) 2.5f else .8f)) }
            is FaceLayer.Tint -> layer.at.on(face).let { (x, y) -> add(square(x, y, max(layer.width, layer.height) * face.radius)) }
            is FaceLayer.OpenMouth -> add(square(face.mouthX, face.mouthY, face.radius * .6f))
            is FaceLayer.Beam -> add(OverlayRect(0f, 0f, width.toFloat(), height.toFloat()))
            else -> Unit
        }
        return all?.run {
            OverlayRect(max(0f, left), max(0f, top), min(width.toFloat(), right), min(height.toFloat(), bottom))
        }?.takeIf { it.right > it.left && it.bottom > it.top }
    }

    private fun square(x: Float, y: Float, half: Float) = OverlayRect(x - half, y - half, x + half, y + half)

    // ---------- рисование

    fun draw(canvas: OverlayCanvas, left: Float, top: Float) {
        val isOn = time < effect.seconds
        if (isOn) for (layer in effect.layers) for (face in faces) when (layer) {
            is FaceLayer.Tint -> tint(canvas, layer, face, left, top)
            is FaceLayer.OpenMouth -> openMouth(canvas, layer, face, left, top)
            else -> Unit
        }
        for ((_, field) in fields) sheet.draw(canvas, field, left, top)
        for (it in flying) {
            val shown = min(1f, it.age / .12f) * min(1f, (it.layer.life - it.age) / .3f)
            emoji(canvas, it.emoji, left + it.x, top + it.y, it.size * shown, it.angle)
        }
        if (isOn) for (layer in effect.layers) for (face in faces) when (layer) {
            is FaceLayer.Sticker -> sticker(canvas, layer, face, left, top)
            is FaceLayer.Beam -> beam(canvas, layer, face, left, top)
            else -> Unit
        }
    }

    private fun tint(canvas: OverlayCanvas, layer: FaceLayer.Tint, face: Face, left: Float, top: Float) {
        val shown = appear(layer.phase, .6f)
        if (shown <= 0) return
        val (x, y) = layer.at.on(face)
        val r = face.radius
        val restore = canvas.save()
        canvas.rotate(face.angle(), left + x, top + y)
        // край мягкий: несколько овалов один в другом
        val color = layer.color and 0xFFFFFF or (((layer.color ushr 24) * shown / TINT_RINGS).toInt() shl 24)
        for (i in 0 until TINT_RINGS) {
            val k = 1 - i * .11f
            val w = layer.width / 2 * r * k
            val h = layer.height / 2 * r * k
            canvas.fillOval(left + x - w, top + y - h, left + x + w, top + y + h, color)
        }
        canvas.restoreToCount(restore)
    }

    private fun openMouth(canvas: OverlayCanvas, layer: FaceLayer.OpenMouth, face: Face, left: Float, top: Float) {
        val phase = layer.phases.firstOrNull { now() in it } ?: return
        // открылся, дрожит, закрылся
        val shown = appear(phase, .12f)
        val r = face.radius
        val w = r * .25f * (.6f + .4f * shown)
        val h = max(r * .22f * shown, face.mouthOpen * r * .5f)
        val x = left + face.mouthX
        val y = top + face.mouthY + sin(time * 40) * r * .01f
        val restore = canvas.save()
        canvas.rotate(face.angle(), x, y)
        canvas.fillOval(x - w * 1.16f, y - h * 1.18f, x + w * 1.16f, y + h * 1.18f, LIPS)
        canvas.fillOval(x - w, y - h, x + w, y + h, THROAT)
        canvas.restoreToCount(restore)
    }

    private fun sticker(canvas: OverlayCanvas, layer: FaceLayer.Sticker, face: Face, left: Float, top: Float) {
        val shown = appear(layer.phase, if (layer.dropsIn) .7f else .22f)
        if (shown <= 0) return
        val (x, y) = layer.at.on(face)
        val fall = if (layer.dropsIn) (1 - shown) * (1 - shown) * 2.2f * face.radius else 0f
        val size = layer.size * face.radius * if (layer.dropsIn) min(1f, shown * 4) else pop(shown)
        emoji(
            canvas, layer.emoji, left + x - face.downX * fall, top + y - face.downY * fall, size,
            face.angle() + sin(time * 6) * layer.sway,
        )
    }

    private fun beam(canvas: OverlayCanvas, layer: FaceLayer.Beam, face: Face, left: Float, top: Float) {
        val phase = layer.phases.firstOrNull { now() in it } ?: return
        val shown = appear(phase, .1f)
        val (x, y) = layer.from.on(face)
        val aim = Aim.FACING.of(face)
        val r = face.radius
        val length = max(width, height) * 1.2f * shown
        val restore = canvas.save()
        canvas.rotate((atan2(-aim.x, aim.y) * 180 / PI).toFloat(), left + x, top + y)
        // от свечения к белой сердцевине
        for ((k, alpha) in BEAM) {
            val half = layer.width * r * k * (1 + sin(time * 50) * .08f) / 2
            val color = if (k < .3f) WHITE_HOT else layer.color and 0xFFFFFF or (alpha shl 24)
            canvas.fillRoundRect(left + x - half, top + y - half, left + x + half, top + y + length, half, color)
        }
        canvas.restoreToCount(restore)
    }

    private fun emoji(canvas: OverlayCanvas, emoji: String, x: Float, y: Float, size: Float, degrees: Float) {
        if (size < 2) return
        val restore = canvas.save()
        canvas.rotate(degrees, x, y)
        canvas.drawTextCentered(emoji, x, y + size * EMOJI_BASELINE, size * EMOJI_SIZE, bold = false, color = OPAQUE)
        canvas.restoreToCount(restore)
    }

    // ---------- время и место

    private fun now(): Float = time / effect.seconds

    private fun List<ClosedFloatingPointRange<Float>>.isOn(): Boolean = any { now() in it }

    /** 0..1: появляется и пропадает за [seconds] у краёв [phase]. */
    private fun appear(phase: ClosedFloatingPointRange<Float>, seconds: Float): Float {
        val from = (now() - phase.start) * effect.seconds / seconds
        val to = (phase.endInclusive - now()) * effect.seconds / seconds
        return min(from, to).coerceIn(0f, 1f)
    }

    /** Чуть больше нужного и обратно — наклейка «шлёпается». */
    private fun pop(shown: Float): Float = shown * (1 + .25f * sin(shown * PI.toFloat()))

    private class Way(val x: Float, val y: Float)

    private fun Aim.of(face: Face): Way = when (this) {
        Aim.DOWN -> Way(face.downX, face.downY)
        Aim.UP -> Way(-face.downX, -face.downY)
        Aim.FACING -> {
            // лицом в камеру направления нет: понемногу водим из стороны в сторону
            val side = (face.turn * 2.2f + sin(time * 2.2f + face.id) * .35f).coerceIn(-1f, 1f)
            val down = 1 - abs(side) * .8f
            val length = max(1e-3f, kotlin.math.hypot(side, down))
            Way((face.downY * side + face.downX * down) / length, (-face.downX * side + face.downY * down) / length)
        }
    }

    private class Drop(
        val layer: FaceLayer.Pour, var x: Float, var y: Float, var vx: Float, var vy: Float,
        val radius: Float, val pull: Float, val stripe: Int,
    ) {
        var age = 0f
        fun move(dt: Float) {
            age += dt
            vy += pull * dt
            x += vx * dt
            y += vy * dt
        }
    }

    private class Flying(
        val layer: FaceLayer.Burst, val emoji: String, var x: Float, var y: Float, var vx: Float, var vy: Float,
        val size: Float, val pull: Float, var angle: Float, val turn: Float,
    ) {
        var age = 0f
        fun move(dt: Float) {
            age += dt
            vy += pull * dt
            x += vx * dt
            y += vy * dt
            angle += turn * dt
        }
    }

    /** Комок: вылетел изо рта, шлёпнулся на стекло, постоял и сполз. Размеры — в долях кадра: стекло одно для всех лиц. */
    private inner class Gob(val layer: FaceLayer.Splash, val faceId: Int, val start: Float, val flight: Float) {
        private val unit = min(width, height) / 720f
        private val targetX = random.nextFloat() * width
        private val targetY = random.nextFloat() * height * .95f
        private val radius = (16 + random.nextFloat() * 19) * unit
        private val stripe = random.nextInt(STRIPES)
        private val lumps = buildList {
            add(floatArrayOf(0f, 0f, radius * 2))
            repeat(5) { add(around(radius * (1 + random.nextFloat()), radius * (.7f + random.nextFloat() * .7f))) }
            repeat(6) { add(around(radius * (2.7f + random.nextFloat() * 2), (3.5f + random.nextFloat() * 6) * unit)) }
        }
        private val isDripping = random.nextFloat() < .8f
        private val dripX = (random.nextFloat() - .5f) * radius * 2.2f
        private val dripWidth = (5 + random.nextFloat() * 5) * unit
        private val dripSpeed = (18 + random.nextFloat() * 44) * unit
        private var fromX = 0f
        private var fromY = 0f

        private fun around(distance: Float, size: Float): FloatArray {
            val angle = random.nextFloat() * 2 * PI.toFloat()
            return floatArrayOf(cos(angle) * distance, sin(angle) * distance, size)
        }

        fun fill(field: LiquidField, wet: Float) {
            val age = time - start - flight
            if (age < 0) {
                val way = 1 + age / flight
                if (way < 0) return
                faces.firstOrNull { it.id == faceId }?.let { face ->
                    val (x, y) = layer.from.on(face)
                    fromX = x
                    fromY = y
                }
                if (fromX == 0f && fromY == 0f) return
                val x = fromX + (targetX - fromX) * way
                val y = fromY + (targetY - fromY) * way - sin(way * PI.toFloat()) * 70 * unit
                return field.drop(x, y, radius * (.3f + 2 * way * way), stripe)
            }
            val slide = if (age < .9f) 0f else min(260f, 26 * (age - .9f) * (age - .9f)) * unit
            val squash = 1 + .25f * max(0f, 1 - age / .18f)
            for ((x, y, size) in lumps) field.drop(targetX + x * squash, targetY + slide + y * squash, size * wet * squash * .62f, stripe)
            if (!isDripping) return
            val length = radius * 2.8f + dripSpeed * age
            var y = 0f
            while (y < length) {
                field.drop(targetX + dripX, targetY + slide + y, dripWidth * wet, stripe)
                y += 7 * unit
            }
            field.drop(targetX + dripX, targetY + slide + length, dripWidth * 1.6f * wet, stripe)
        }
    }

    internal companion object {
        const val TAIL_S = 1.5f
        private const val MAX_STEP_S = .05f
        private const val STRIPES = 6
        private const val PAD = 2

        // потолки на случай толпы в кадре: эффект беднеет, а эфир не тормозит
        private const val MAX_DROPS = 900
        private const val MAX_GOBS = 48
        private const val MAX_FLYING = 90

        private const val TINT_RINGS = 5
        private const val OPAQUE = -0x1
        private const val WHITE_HOT = -0x111112
        private const val LIPS = 0xFF7C2A34.toInt()
        private const val THROAT = 0xFF4A1420.toInt()
        private val BEAM = listOf(2.6f to 50, 1.7f to 90, 1f to 235, .25f to 255)

        // эмодзи обоих систем: рисунок чуть ниже и выше кегля
        private const val EMOJI_BASELINE = .35f
        private const val EMOJI_SIZE = .95f
    }
}

/** Место на лице в пикселях кадра. */
internal fun Spot.on(face: Face): Pair<Float, Float> {
    val x: Float
    val y: Float
    when (at) {
        SpotAt.MOUTH -> { x = face.mouthX; y = face.mouthY }
        SpotAt.EYE_LEFT -> { x = face.x(FacePart.EYE_LEFT); y = face.y(FacePart.EYE_LEFT) }
        SpotAt.EYE_RIGHT -> { x = face.x(FacePart.EYE_RIGHT); y = face.y(FacePart.EYE_RIGHT) }
        SpotAt.EYES -> { x = face.eyesX; y = face.eyesY }
        SpotAt.NOSE -> { x = face.x(FacePart.NOSE); y = face.y(FacePart.NOSE) }
        SpotAt.FOREHEAD -> { x = face.x(FacePart.FOREHEAD); y = face.y(FacePart.FOREHEAD) }
        SpotAt.CHIN -> { x = face.x(FacePart.CHIN); y = face.y(FacePart.CHIN) }
        SpotAt.FACE -> {
            x = (face.x(FacePart.FOREHEAD) + face.x(FacePart.CHIN)) / 2
            y = (face.y(FacePart.FOREHEAD) + face.y(FacePart.CHIN)) / 2
        }
    }
    // вправо у лица — перпендикуляр к его низу
    return x + (face.downY * across + face.downX * down) * face.radius to y + (-face.downX * across + face.downY * down) * face.radius
}

/** Наклон головы в градусах по часовой стрелке. */
internal fun Face.angle(): Float = (atan2(-downX, downY) * 180 / PI).toFloat()
