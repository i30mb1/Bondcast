package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** То, что обязан каждый эффект: пережить любой кадр, сдержать обещания [ArtGpu] и не сломать драйвер телефона. */
class AllArtsTest {

    private val points = SintelFace()

    @Test
    fun every_look_draws_any_frame() = forAll { look, isLight ->
        // 1000×563 на два и на три не делятся: вырез у края вышел бы за картинку
        for ((name, faces) in SCENES) for ((width, height) in listOf(1920 to 1080, 1080 to 1920, 1000 to 563)) {
            val gpu = CheckedGpu()
            val art = faceArt(look, isLight, gpu)
            val output = CheckedGpu.Output(width, height)
            prepare(art, width, height)
            // второй показ — на том же, что собрано для первого
            repeat(2) {
                art.restart()
                for (i in 0 until (art.lengthNs * FPS / 1_000_000_000L).toInt() + 1) {
                    val at = i * 1_000_000_000L / FPS
                    art.draw(ArtFrame(CheckedGpu.Texture("camera"), output, at), faces(points, i), at)
                    val last = gpu.lines.last { !it.startsWith(" ") }
                    assertTrue(last.startsWith("output "), "$look, $name, кадр $i кончается на $last")
                }
            }
        }
    }

    @Test
    fun every_look_follows_the_size_of_the_frame() = forAll { look, isLight ->
        val gpu = CheckedGpu()
        val art = faceArt(look, isLight, gpu)
        prepare(art, 1920, 1080)
        prepare(art, 1080, 1920)
        art.release()
        assertTrue(gpu.isEmpty)
    }

    /** Срок сборки — [FaceShow.PREPARE], а в темноте камера даёт и 10 к/с. Остаток срока — программам, которые чип собирает дольше кадра. */
    @Test
    fun every_look_is_ready_in_time() = forAll { look, isLight ->
        for (isAside in listOf(true, false)) {
            val parts = prepare(faceArt(look, isLight, CheckedGpu(buildsAside = isAside)), 1920, 1080)
            assertTrue(parts <= PARTS, "$look, простой $isLight, программы в стороне $isAside: частей $parts")
        }
    }

    @Test
    fun poor_chip_breaks_every_look_once() = forAll { look, isLight ->
        val art = faceArt(look, isLight, CheckedGpu(doesHalf = false))
        assertFalse(art.prepare(1920, 1080))
        assertTrue(art.isBroken)
        assertFalse(art.prepare(1920, 1080))
    }

    @Test
    fun shaders_are_safe_for_phones() = forAll { look, isLight ->
        val gpu = CheckedGpu()
        prepare(faceArt(look, isLight, gpu), 1920, 1080)
        assertTrue(gpu.specs.isNotEmpty())
        assertEquals(gpu.specs.size, gpu.specs.map { it.name }.toSet().size, "$look: имена программ повторяются")
        for (spec in gpu.specs) {
            assertTrue(spec.header.startsWith("#version 300 es\n"), "$look: #version должен стоять первым")
            assertEquals(isLight, spec.isLight)
            for (text in listOf(spec.vertex, spec.fragment)) {
                val where = "$look, ${spec.name}"
                assertTrue(text.all { it.code < 128 }, "$where: чужие знаки ${text.filter { it.code >= 128 }}")
                assertTrue("//" !in text && "/*" !in text, "$where: комментарий")
                // длина цикла из uniform ломает Adreno 825
                assertEquals(LOOP.findAll(text).count(), Regex("\\bfor\\s*\\(").findAll(text).count(), "$where: длина цикла — не число")
                assertTrue(!Regex("\\bwhile\\b").containsMatchIn(text), "$where: while")
            }
        }
    }

    private fun forAll(check: (FaceLook, Boolean) -> Unit) {
        for (look in FaceLook.entries) for (isLight in listOf(false, true)) check(look, isLight)
    }

    /** Без ошибок и не вечно. @return сколько ушло кадров камеры. */
    private fun prepare(art: FaceArt, width: Int, height: Int): Int {
        repeat(1000) {
            if (art.prepare(width, height)) return it + 1
            check(!art.isBroken) { "не собрался" }
        }
        error("так и не собрался")
    }

    private companion object {
        /** Реже камеры, чтобы тест не тянулся. */
        const val FPS = 15

        const val PARTS = 30
        val LOOP = Regex("""\bfor\s*\(\s*int\s+\w+\s*=\s*-?\d+\s*;\s*\w+\s*<=?\s*\d+\s*;[^)]*\)""")
        val SCENES = listOf<Pair<String, (SintelFace, Int) -> List<ArtFace>>>(
            "никого" to { _, _ -> emptyList() },
            "одно лицо" to { p, i -> listOf(p.face(1, i, 0f)) },
            "четыре лица" to { p, i -> List(4) { p.face(it + 1, i, it * 420f) } },
            "лицо теряется и приходит под другим номером" to { p, i -> if (i / 10 % 2 == 0) listOf(p.face(i / 10, i, 0f)) else emptyList() },
            "лица сменяются" to { p, i -> List(2) { p.face(i / 8 + it, i, (i / 8 + it) % 5 * 900f) } },
            "лицо за краем кадра" to { p, i -> listOf(p.face(1, i, -1500f, down = 700f)) },
        )
    }
}
