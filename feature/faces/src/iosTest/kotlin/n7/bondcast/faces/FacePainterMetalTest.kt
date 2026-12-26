package n7.bondcast.faces

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.kCVPixelFormatType_32BGRA
import platform.Metal.MTLClearColorMake
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLLoadActionClear
import platform.Metal.MTLOriginMake
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLSizeMake
import platform.Metal.MTLStoreActionStore
import platform.posix.getenv
import platform.posix.memcpy
import platform.posix.usleep
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Показ целиком, от кадра камеры до кадра эфира, только точки лица готовые — Синтел из [VomitGolden].
 *
 * Metal есть лишь у загруженного симулятора: `BOOTED_SIMULATOR=<udid> ./gradlew :feature:faces:iosSimulatorArm64Test`. Картинки для глаз —
 * ещё и `FACES_OUT=<папка>`.
 */
@OptIn(ExperimentalForeignApi::class)
class FacePainterMetalTest {

    /** Модель, которая всё знает заранее. */
    private inner class Sight(private val width: Int, private val faces: Int = 1) : FaceSight {
        @Volatile
        var snapped = 0

        @Volatile
        var found = 0

        @Volatile
        var isBlind = false

        override fun snap(frame: CVPixelBufferRef, timeMs: Long): Boolean {
            snapped++
            return true
        }

        override fun find(points: CPointer<FloatVar>, maxFaces: Int): Int {
            assertEquals(4, maxFaces)
            if (!isBlind) for (i in 0 until faces) {
                val mesh = sintel.face(i, frame = 0, shift = i * 600f - (faces - 1) * 300f).mesh
                val scaled = FloatArray(mesh.size) { mesh[it] * width / 1920 }
                scaled.usePinned { memcpy(points + (i * scaled.size).toLong(), it.addressOf(0), (scaled.size * 4).convert()) }
            }
            found++
            return if (isBlind) 0 else faces
        }

        private operator fun CPointer<FloatVar>.plus(count: Long): CPointer<FloatVar>? =
            interpretCPointer(rawValue + count * 4)
    }

    private val sintel = SintelFace()
    private var timeNs = 1_000_000_000L

    private fun painter(sight: FaceSight, isHot: Boolean = false, limit: Duration = 20.seconds) =
        FacePainter(sight, { isHot }, FaceTracker(), limit)

    private fun hasMetal() = (MTLCreateSystemDefaultDevice() != null).also { if (!it) println("ПРОПУЩЕНО: у симулятора нет Metal, эффект не нарисован") }

    /** Кожа с плавным светом: на ровном не видно ни переворота, ни сдвига. */
    private fun room(width: Int, height: Int) = CameraPicture.bytesOf(width, height) { x, y ->
        val light = .55f + .35f * x / width - .25f * y / height
        floatArrayOf(.95f * light, .72f * light, .6f * light)
    }

    private fun FacePainter.start(look: FaceLook, target: FaceTarget = FaceTarget.MAIN, parts: Set<LookPart> = look.usualParts): Deferred<Result<Unit>> {
        val playing = CoroutineScope(Dispatchers.Default).async { runCatching { play(look, target, parts) } }
        while (!isActive && !playing.isCompleted) usleep(500u)
        return playing
    }

    /** Кадры камеры, пока показ не кончится. @param see время от первого кадра с эффектом, с, и что ушло в эфир. */
    private fun FacePainter.show(
        playing: Deferred<Result<Unit>>,
        sight: Sight,
        clean: ByteArray,
        width: Int,
        height: Int,
        fps: Int = 24,
        see: (seconds: Double, after: ByteArray) -> Unit = { _, _ -> },
    ): Result<Unit> {
        val picture = CameraPicture(width, height)
        var startedNs = 0L
        while (!playing.isCompleted) {
            picture.fill(clean)
            val asked = sight.found
            timeNs += 1_000_000_000L / fps
            draw(picture.buffer, timeNs)
            // за настоящее время кадра модель успевала бы
            var waited = 0
            while (sight.found == asked && isActive && waited++ < 200) usleep(500u)
            val after = picture.bytes()
            if (startedNs == 0L && times.count > 0) startedNs = timeNs
            if (startedNs != 0L) see((timeNs - startedNs) / 1e9, after)
        }
        picture.release()
        return runBlocking { withTimeout(10.seconds) { playing.await() } }
    }

    private fun save(bytes: ByteArray, width: Int, height: Int, name: String) {
        val folder = getenv("FACES_OUT")?.toKString() ?: return
        CameraPicture.save(bytes, width, height, "$folder/$name.png")
    }

    private fun biggestShift(a: ByteArray, b: ByteArray) = a.indices.maxOf { abs((a[it].toInt() and 255) - (b[it].toInt() and 255)) }

    /** Середина губ и низ лица в точках кадра. */
    private fun mouth(width: Int): Pair<Int, Int> {
        val mesh = sintel.face(0, 0, 0f).mesh
        fun at(point: Int, axis: Int) = mesh[point * 3 + axis] * width / 1920
        return ((at(13, 0) + at(14, 0)) / 2).toInt() to ((at(13, 1) + at(14, 1)) / 2).toInt()
    }

    private fun shows(look: FaceLook, width: Int, height: Int, isHot: Boolean, isLiquid: (r: Float, g: Float, b: Float) -> Boolean) {
        if (!hasMetal()) return
        val sight = Sight(width)
        val clean = room(width, height)
        val (mouthX, mouthY) = mouth(width)
        val chin = (sintel.face(0, 0, 0f).mesh[152 * 3 + 1] * width / 1920).toInt()
        fun liquid(after: ByteArray, y: Int) = (0 until width step 2).count { x ->
            Yuv.rgb(after, width, height, x, y).let { isLiquid(it[0], it[1], it[2]) }
        }
        assertEquals(0, liquid(clean, chin), "кожа похожа на жидкость, проверять нечего")

        val moments = listOf(.0, .25, .5, .8, 1.3, 1.7, 2.6, 3.4, 4.2, 4.8)
        val seen = ArrayList<Pair<Double, ByteArray>>()
        val result = painter(sight, isHot).run {
            show(start(look), sight, clean, width, height) { t, after ->
                // рисунок смотрим потом: показ, которому долго не дают кадров, кончается сам
                if (seen.size < moments.size && t >= moments[seen.size]) seen += t to after
                val corner = 40
                for (y in 0 until corner) for (x in 0 until corner) assertEquals(clean[y * width + x], after[y * width + x], "угол $x,$y на $t с")
            }
        }
        assertEquals(Unit, result.getOrThrow())
        assertEquals(moments.size, seen.size)
        for ((i, moment) in seen.withIndex()) save(moment.second, width, height, "${look.id}-$width${if (isHot) "-light" else ""}-${moments[i]}")
        val poured = seen[3].second
        assertTrue(liquid(poured, chin) > width / 50, "струи у подбородка нет")
        assertTrue(liquid(poured, height - 6) > width / 50, "струя не достала до низа")
        // вверх она течь не может: так выглядел бы переворот
        assertEquals(0, liquid(poured, mouthY - (chin - mouthY)), "жидкость над ртом")
        // между волнами видно тёмный рот
        val inside = Yuv.rgb(seen[4].second, width, height, mouthX, mouthY)
        val was = Yuv.rgb(clean, width, height, mouthX, mouthY)
        assertTrue((0..2).all { inside[it] < was[it] * .6f }, "рот не открылся: ${inside.toList()} вместо ${was.toList()}")
        // отыграл — кадр прежний
        assertTrue(liquid(seen.last().second, chin) == 0)
    }

    @Test
    fun `рвота льётся изо рта вниз и не трогает остальное`() =
        shows(FaceLook.VOMIT, 1920, 1080, isHot = false) { r, g, b -> g > r && g > b + .1f }

    @Test
    fun `радуга простого вида в другом размере`() =
        shows(FaceLook.RAINBOW, 1280, 720, isHot = true) { r, g, b -> maxOf(g, b) > r + .1f }

    /**
     * Показ целиком; то, чего в комнате нет, видно в середине показа и пропало к концу.
     *
     * @param at в какие секунды цвет должен быть. Времена и [LEAST] взяты из записи такого же показа, проигранной в Chrome.
     */
    private fun plays(
        look: FaceLook, width: Int, height: Int, isHot: Boolean, at: List<Double>, isIt: (now: FloatArray, was: FloatArray) -> Boolean,
        parts: Set<LookPart> = look.usualParts,
    ) {
        if (!hasMetal()) return
        val sight = Sight(width)
        val clean = room(width, height)
        fun share(picture: ByteArray): Float {
            val found = (0 until height step 4).sumOf { y ->
                (0 until width step 4).count { x -> isIt(Yuv.rgb(picture, width, height, x, y), Yuv.rgb(clean, width, height, x, y)) }
            }
            return found * 16f / (width * height)
        }
        assertEquals(0f, share(clean), "в комнате такое уже есть, проверять нечего")

        val moments = (listOf(.3, .8, 1.3, 1.8, 2.3, 2.8, 3.3, 3.8, 4.3, 4.8) + at).distinct().sorted()
        val seen = ArrayList<ByteArray>()
        var last = clean
        val result = painter(sight, isHot).run {
            show(start(look, parts = parts), sight, clean, width, height) { t, after ->
                if (seen.size < moments.size && t >= moments[seen.size]) seen += after
                last = after
            }
        }
        assertEquals(Unit, result.getOrThrow())
        assertEquals(moments.size, seen.size)
        for ((i, picture) in seen.withIndex()) save(picture, width, height, "${(listOf(look.id) + (parts - look.usualParts).map { it.id }).joinToString("-")}-$width${if (isHot) "-light" else ""}-${moments[i]}")
        for (moment in at) share(seen[moments.indexOf(moment)]).let { assertTrue(it > LEAST, "$look, $moment с: эффекта в кадре $it") }
        assertEquals(0f, share(last), "$look не ушёл")
    }

    private fun isBlack(now: FloatArray, was: FloatArray) = now.max() < .2f
    private fun isPink(now: FloatArray, was: FloatArray) = now[0] > now[1] + .2f && now[2] > now[1]
    private fun isGold(now: FloatArray, was: FloatArray) = now[0] > now[2] + .4f && now[1] > now[2] + .15f

    /** Точка заметно другая — для видов, где лицо остаётся своего цвета. */
    private fun isChanged(now: FloatArray, was: FloatArray) = (0..2).any { abs(now[it] - was[it]) > .15f }

    @Test
    fun `чёрная дыра прилетает и пропадает`() = plays(FaceLook.HOLE, 1920, 1080, isHot = false, at = listOf(2.8, 3.3), ::isBlack)

    @Test
    fun `чёрная дыра простого вида в другом размере`() = plays(FaceLook.HOLE, 1280, 720, isHot = true, at = listOf(2.8, 3.3), ::isBlack)

    @Test
    fun `жвачка надувается и липнет к лицу`() = plays(FaceLook.GUM, 1920, 1080, isHot = false, at = listOf(1.8, 3.3), ::isPink)

    @Test
    fun `жвачка простого вида в другом размере`() = plays(FaceLook.GUM, 1280, 720, isHot = true, at = listOf(1.8, 3.3), ::isPink)

    @Test
    fun `золотая маска застывает на лице`() = plays(FaceLook.MIDAS, 1920, 1080, isHot = false, at = listOf(1.8, 2.8), ::isGold)

    @Test
    fun `золотая маска простого вида в другом размере`() = plays(FaceLook.MIDAS, 1280, 720, isHot = true, at = listOf(1.8, 2.8), ::isGold)

    @Test
    fun `безумные глаза надуваются и пропадают`() = plays(FaceLook.CRAZY, 1920, 1080, isHot = false, at = listOf(1.3, 2.8), ::isChanged)

    @Test
    fun `безумные глаза простого вида в другом размере`() = plays(FaceLook.CRAZY, 1280, 720, isHot = true, at = listOf(1.3, 2.8), ::isChanged)

    @Test
    fun `злость пышет паром и огнём и пропадает`() = plays(FaceLook.RAGE, 1920, 1080, isHot = false, at = listOf(1.8, 2.8), ::isChanged)

    @Test
    fun `злость простого вида в другом размере`() = plays(FaceLook.RAGE, 1280, 720, isHot = true, at = listOf(1.8, 2.8), ::isChanged)

    @Test
    fun `рога растут и уходят вместе со злостью`() =
        plays(FaceLook.RAGE, 1920, 1080, isHot = false, at = listOf(1.8, 2.8), ::isChanged, parts = LookPart.entries.toSet())

    @Test
    fun `рога простого вида в другом размере`() =
        plays(FaceLook.RAGE, 1280, 720, isHot = true, at = listOf(1.8, 2.8), ::isChanged, parts = LookPart.entries.toSet())

    @Test
    fun `рыдания заливают лицо и пропадают`() = plays(FaceLook.CRY, 1920, 1080, isHot = false, at = listOf(1.3, 3.3), ::isChanged)

    @Test
    fun `рыдания простого вида в другом размере`() = plays(FaceLook.CRY, 1280, 720, isHot = true, at = listOf(1.3, 3.3), ::isChanged)

    @Test
    fun `хмельное лицо косит на пузырь и трезвеет`() = plays(FaceLook.TIPSY, 1920, 1080, isHot = false, at = listOf(4.8, 5.0), ::isChanged)

    @Test
    fun `хмельное лицо простого вида в другом размере`() = plays(FaceLook.TIPSY, 1280, 720, isHot = true, at = listOf(4.8, 5.0), ::isChanged)

    @Test
    fun `без эффекта кадр возвращается тем же`() {
        if (!hasMetal()) return
        val (width, height) = 640 to 360
        val sight = Sight(width)
        // и числа за пределами размаха: в RGB они обрезаются
        val noise = Random(7).nextBytes(width * height * 3 / 2)
        val picture = CameraPicture(width, height)
        val painter = painter(sight)
        val playing = painter.start(FaceLook.VOMIT)
        // эффект начнётся с первого же кадра, где он готов: на нём и ещё на двух он ничего не меняет
        var drawn = 0
        while (drawn < 2) {
            picture.fill(noise)
            val asked = sight.found
            timeNs += 1_000_000
            painter.draw(picture.buffer, timeNs)
            var waited = 0
            while (sight.found == asked && waited++ < 2000) usleep(500u)
            assertTrue(biggestShift(noise, picture.bytes()) <= 1)
            if (painter.times.count > drawn) drawn++
            // сорвался — дальше эффекта не будет, и ждали бы вечно
            assertFalse(playing.isCompleted, "показ сорвался")
        }
        playing.cancel()
        picture.release()
    }

    @Test
    fun `цвета в RGB и обратно верные и строки на месте`() {
        val chip = MetalChip.create() ?: return
        val (width, height) = 64 to 32
        // верх красный, низ синий
        val picture = CameraPicture(width, height).also { it.fill(CameraPicture.bytesOf(width, height) { _, y -> if (y < 16) RED else BLUE }) }
        val gpu = MetalShowGpu(chip, FaceModel({ error("") }, { _, _ -> }, {}), Sight(width), 20.seconds, FrameTimes())
        while (!gpu.isReady) usleep(500u)
        val frame = CameraFrame(picture.buffer)
        gpu.slots.make(0, width, height)
        gpu.begin()
        gpu.slots.put(0, frame)
        val shown = (gpu.slots.picture(0) as MetalTexture).texture
        val read = assertNotNull(chip.device.newBufferWithLength((256 * height).convert(), 0u))
        // эффект нарисовал сплошной цвет
        val now = gpu.screen.open(frame)
        val pass = MTLRenderPassDescriptor()
        pass.colorAttachments.objectAtIndexedSubscript(0u).run {
            texture = now
            loadAction = MTLLoadActionClear
            clearColor = MTLClearColorMake(GREEN[0].toDouble(), GREEN[1].toDouble(), GREEN[2].toDouble(), 1.0)
            storeAction = MTLStoreActionStore
        }
        val paint = assertNotNull(chip.queue.commandBuffer())
        assertNotNull(paint.renderCommandEncoderWithDescriptor(pass)).endEncoding()
        paint.commit()
        gpu.end()
        val copy = assertNotNull(chip.queue.commandBuffer())
        assertNotNull(copy.blitCommandEncoder()).run {
            copyFromTexture(
                shown, 0u, 0u, MTLOriginMake(0u, 0u, 0u), MTLSizeMake(width.convert(), height.convert(), 1u),
                read, 0u, 256u, (256 * height).convert(),
            )
            endEncoding()
        }
        copy.commit()
        copy.waitUntilCompleted()
        val pixels = assertNotNull(read.contents()).reinterpret<UByteVar>()
        // строка 0 у эффекта — нижняя
        for ((row, color) in listOf(2 to BLUE, height - 3 to RED)) for (i in 0..2) {
            assertEquals(color[i], pixels[row * 256 + 20 * 4 + i].toFloat() / 255, .02f, "строка $row, цвет $i")
        }
        val expected = CameraPicture.bytesOf(width, height) { _, _ -> GREEN }
        assertTrue(biggestShift(expected, picture.bytes()) <= 1)
        picture.release()
    }

    @Test
    fun `второй показ подряд и смена размера посреди него`() {
        if (!hasMetal()) return
        val sight = Sight(1280)
        val painter = painter(sight)
        val big = room(1280, 720)
        assertTrue(painter.show(painter.start(FaceLook.VOMIT), sight, big, 1280, 720).isSuccess)
        val asked = sight.snapped
        val playing = painter.start(FaceLook.RAINBOW)
        val small = room(640, 360)
        val pictures = mapOf(big to CameraPicture(1280, 720), small to CameraPicture(640, 360))
        var changed = 0
        var i = 0
        while (!playing.isCompleted) {
            val clean = if (i++ in 20..45) small else big
            val picture = pictures.getValue(clean)
            picture.fill(clean)
            timeNs += 1_000_000_000L / 24
            painter.draw(picture.buffer, timeNs)
            usleep(3000u)
            if (!picture.bytes().contentEquals(clean)) changed++
        }
        assertTrue(runBlocking { playing.await() }.isSuccess)
        assertTrue(changed > 60, "изменённых кадров $changed")
        assertTrue(sight.snapped > asked)
        pictures.values.forEach { it.release() }

        // после показа ни модель, ни чип не работают
        val after = sight.snapped
        val rest = CameraPicture(1280, 720).also { it.fill(big) }
        repeat(5) { painter.draw(rest.buffer, timeNs) }
        assertContentEquals(big, rest.bytes())
        assertEquals(after, sight.snapped)
        rest.release()
    }

    @Test
    fun `свернули посреди показа — кончился сразу а после возврата снова играет`() {
        if (!hasMetal()) return
        val sight = Sight(640)
        val painter = painter(sight)
        val clean = room(640, 360)
        val picture = CameraPicture(640, 360)
        val first = painter.start(FaceLook.VOMIT)
        var changed = 0
        while (changed < 10) {
            picture.fill(clean)
            timeNs += 40_000_000
            painter.draw(picture.buffer, timeNs)
            usleep(2000u)
            if (!picture.bytes().contentEquals(clean)) changed++
            assertFalse(first.isCompleted, "показ сорвался")
        }
        painter.setAway(true)
        // показ уже был на экране, поэтому это не отказ
        assertTrue(runBlocking { withTimeout(1.seconds) { first.await() } }.isSuccess)
        picture.fill(clean)
        painter.draw(picture.buffer, timeNs + 1)
        assertContentEquals(clean, picture.bytes())

        assertFailsWith<NoEffectException> { runBlocking { painter.play(FaceLook.VOMIT, FaceTarget.MAIN) { error("начался") } } }
        painter.setAway(false)
        assertTrue(painter.show(painter.start(FaceLook.VOMIT), sight, clean, 640, 360).isSuccess)
        picture.release()
    }

    @Test
    fun `чип не успел и первый кадр — он чистый и показ не начался`() {
        if (!hasMetal()) return
        val sight = Sight(1280)
        val painter = painter(sight, limit = 1.microseconds)
        val clean = room(1280, 720)
        val seen = ArrayList<ByteArray>()
        val result = painter.show(painter.start(FaceLook.VOMIT), sight, clean, 1280, 720) { _, after -> seen += after }
        assertIs<NoEffectException>(result.exceptionOrNull())
        assertTrue(seen.isEmpty())
        assertFalse(painter.isActive)
    }

    @Test
    fun `кадр не того формата — отказ до начала`() {
        if (!hasMetal()) return
        val painter = painter(Sight(1280))
        val playing = painter.start(FaceLook.VOMIT)
        val picture = CameraPicture(1280, 720, kCVPixelFormatType_32BGRA)
        while (!playing.isCompleted) {
            timeNs += 40_000_000
            painter.draw(picture.buffer, timeNs)
            usleep(1000u)
        }
        assertTrue(runBlocking { playing.await() }.exceptionOrNull() is NoEffectException)
        picture.release()
    }

    @Test
    fun `два лица сразу`() {
        if (!hasMetal()) return
        val sight = Sight(1280, faces = 2)
        val clean = room(1280, 720)
        val painter = painter(sight)
        var isSaved = false
        val (x, y) = mouth(1280)
        var sides = 0
        val result = painter.show(painter.start(FaceLook.VOMIT, FaceTarget.ALL), sight, clean, 1280, 720) { t, after ->
            if (t < .7 || isSaved) return@show
            isSaved = true
            save(after, 1280, 720, "vomit-two-0.7")
            for (shift in listOf(-200, 200)) if ((0 until 100).any { abs(after[(y + it) * 1280 + x + shift] - clean[(y + it) * 1280 + x + shift]) > 10 }) sides++
        }
        assertTrue(result.isSuccess)
        assertEquals(2, sides)
    }

    private companion object {
        /** Доля кадра; в записи — от 0,017. */
        const val LEAST = .008f
        val RED = floatArrayOf(.8f, .1f, .1f)
        val BLUE = floatArrayOf(.1f, .2f, .9f)
        val GREEN = floatArrayOf(.2f, .7f, .3f)
    }
}
