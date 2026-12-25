package n7.bondcast.faces

/** Числа о лицах для шейдеров, по четыре на лицо. */
internal class VomitUniforms {

    /** Щёки на картинке, откуда берём свет: по местам лиц. */
    val cheeks = FloatArray(VomitScene.FACES * 4)

    /** Куда стекает плёнка, насколько сохнет и насколько сходит: по местам лиц. */
    val gravity = FloatArray(VomitScene.FACES * 4)

    // дальше — подряд, только занятые места; порядок чисел описан в VomitShaders.WARP
    val origin = FloatArray(VomitScene.FACES * 4)
    val axis = FloatArray(VomitScene.FACES * 4)
    val jaw = FloatArray(VomitScene.FACES * 4)
    val lips = FloatArray(VomitScene.FACES * 4)
    val slots = IntArray(VomitScene.FACES)
    var count = 0
        private set

    fun fill(faces: Array<VomitFace>, t: Double, width: Int, height: Int) {
        fillCheeks(faces, width, height, cheeks)
        gravity.fill(0f)
        count = 0
        val drop = VomitScene.JAW * VomitTimeline.jaw(t)
        val puff = VomitTimeline.puff(t)
        val dry = mix(.10, .012, smooth(3.0, 3.35, t)).toFloat()
        val drain = smooth(0.0, .5, VomitTimeline.drain(t)).toFloat()
        for (f in faces) {
            if (!f.isUsed) continue
            val s = f.slot * 4
            gravity[s] = (f.axisY / VomitFilm.WIDTH).toFloat()
            gravity[s + 1] = (f.axisX / VomitFilm.HEIGHT).toFloat()
            gravity[s + 2] = dry
            gravity[s + 3] = drain
            val o = count * 4
            origin[o] = f.x.toFloat()
            origin[o + 1] = f.y.toFloat()
            origin[o + 2] = f.size.toFloat()
            origin[o + 3] = f.jaw.seam.toFloat()
            axis[o] = f.axisX.toFloat()
            axis[o + 1] = f.axisY.toFloat()
            axis[o + 2] = f.jaw.mouthLeft.toFloat()
            axis[o + 3] = f.jaw.mouthRight.toFloat()
            jaw[o] = (drop * f.shown).toFloat()
            jaw[o + 1] = (puff * f.shown).toFloat()
            jaw[o + 2] = f.jaw.cornerLeft.toFloat()
            jaw[o + 3] = f.jaw.cornerRight.toFloat()
            lips[o] = f.jaw.widenLeft.toFloat()
            lips[o + 1] = f.jaw.widenRight.toFloat()
            lips[o + 2] = f.lipLow.toFloat()
            slots[count++] = f.slot
        }
    }
}
