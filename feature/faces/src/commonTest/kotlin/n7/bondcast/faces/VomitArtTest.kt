package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals

/** Порядок проходов; числа сцены сверяет [VomitSceneTest], обещания видеочипу — [AllArtsTest]. */
class VomitArtTest {

    private val gpu = CheckedGpu()
    private val art = VomitArt(FaceLook.VOMIT, isLight = false, gpu)
    private val points = SintelFace()

    @Test
    fun passes_go_in_the_approved_order() {
        val output = CheckedGpu.Output(1920, 1080)
        while (!art.prepare(1920, 1080)) Unit
        art.restart()
        for (i in 0..24) {
            val at = i * 1_000_000_000L / 24
            art.draw(ArtFrame(CheckedGpu.Texture("camera"), output, at), listOf(points.face(1, i, 0f)), at)
            if (i == 0) assertEquals(FIRST, gpu.lines.joinToString("\n"))
        }
        assertEquals(WHOLE, gpu.lines.joinToString("\n"))
    }

    private companion object {
        /** Плёнка прошлого показа стирается, рот ещё закрыт. */
        val FIRST = """
room целиком
  room NONE | cam=camera | вся
  уменьшить room
light поверх
  light MIX 1000 | env=room | вся
film стереть 0 0 192 192
film2 стереть 0 0 192 192
film стереть 192 0 192 192
film2 стереть 192 0 192 192
film стереть 384 0 192 192
film2 стереть 384 0 192 192
film стереть 576 0 192 192
film2 стереть 576 0 192 192
film2 целиком
  film NONE | film=film noiseT=noise | вся
mask с нуля 0 0 0 0
liquid с нуля 0 0 0 0
surface с нуля -200 522 500 0
  surface NONE | A=liquid B=liquid.2 mask=mask noiseT=noise | кусок 0 65 245 352
blur целиком
  blur NONE | src=surface | вся
blur2 целиком
  blur NONE | src=blur | вся
output целиком
  copy NONE | cam=camera | вся
  picture NONE | blurT=blur2 cam=camera env=room lightT=light mask=mask surf=surface | кусок 0 131 489 703
        """.trim()

        /** Секунда показа: работают все программы. */
        val WHOLE = """
room целиком
  room NONE | cam=camera | вся
  уменьшить room
light поверх
  light MIX 154 | env=room | вся
film2 целиком
  film NONE | film=film noiseT=noise | вся
  dab MAX | полоски 95
mask с нуля 0 0 0 0
  mask MAX | сетка 468
  mask MAX | треугольники 720
liquid с нуля 0 0 0 0
  skin ADD | film=film2 noiseT=noise | сетка 468
  segment ADD | noiseT=noise | полоски 626
surface с нуля -200 647 500 0
  surface NONE | A=liquid B=liquid.2 mask=mask noiseT=noise | кусок 139 0 510 505
blur целиком
  blur NONE | src=surface | вся
blur2 целиком
  blur NONE | src=blur | вся
output целиком
  copy NONE | cam=camera | вся
  picture NONE | blurT=blur2 cam=camera env=room lightT=light mask=mask surf=surface | кусок 278 0 1019 1009
  drop OVER | cam=camera env=room lightT=light noiseT=noise surf=surface | полоски 83
        """.trim()
    }
}
