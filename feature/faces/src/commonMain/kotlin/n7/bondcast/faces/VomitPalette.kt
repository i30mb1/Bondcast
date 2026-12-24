package n7.bondcast.faces

/**
 * Цвета в линейном свете, по три числа.
 *
 * @param isStriped цвет идёт полосами поперёк струи, а не по узору течения
 * @param ramp шесть ступеней от тёмного к светлому или полосы радуги
 * @param absorb что забирает тонкий прозрачный слой
 * @param tint 1 — слой красит собой, 0 — забирает по [absorb]
 * @param chunk три вида кусочков еды
 */
internal class VomitPalette(
    val isStriped: Boolean,
    val ramp: FloatArray,
    val absorb: FloatArray,
    val tint: Float,
    val chunk: FloatArray,
) {
    init {
        require(ramp.size == 18 && absorb.size == 3 && chunk.size == 9)
    }

    companion object {
        val NATURAL = VomitPalette(
            isStriped = false,
            ramp = floatArrayOf(
                .125f, .180f, .018f, .185f, .255f, .026f, .275f, .325f, .036f, .43f, .395f, .045f, .54f, .38f, .050f, .70f, .60f, .26f,
            ),
            absorb = floatArrayOf(1.9f, .62f, 4.2f),
            tint = 0f,
            chunk = floatArrayOf(.62f, .20f, .035f, .66f, .50f, .17f, .17f, .15f, .035f),
        )
        val RAINBOW = VomitPalette(
            isStriped = true,
            ramp = floatArrayOf(
                .80f, .020f, .06f, .95f, .25f, .012f, .92f, .72f, .025f, .07f, .60f, .09f, .020f, .30f, .85f, .38f, .05f, .74f,
            ),
            absorb = floatArrayOf(1f, 1f, 1f),
            tint = 1f,
            chunk = floatArrayOf(1f, .85f, .9f, 1f, .95f, .6f, .7f, .95f, 1f),
        )
    }
}
