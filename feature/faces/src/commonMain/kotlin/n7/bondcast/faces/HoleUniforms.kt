package n7.bondcast.faces

/** Числа для видеочипа; порядок в каждом описан в [HoleShaders.PICTURE], [HoleShaders.LAMP] и [HoleShaders.HOLE]. */
internal class HoleUniforms {
    val mouth = FloatArray(4)
    val axis = FloatArray(4)
    val jaw = FloatArray(4)
    val wide = FloatArray(4)
    val cheeks = FloatArray(8)
    val eyes = FloatArray(8)
    val puff = FloatArray(4)
    val hole = FloatArray(4)
    val pull = FloatArray(4)
    val tube = FloatArray(4)
    val along = FloatArray(4)
    val wave = FloatArray(4)
    val lips = FloatArray(4)
    val ball = FloatArray(4)
    val head = FloatArray(2)
    val look = FloatArray(4)
    val lamp = FloatArray(3)
    val pose = FloatArray(4)
}

internal fun FloatArray.put(x: Double, y: Double, z: Double, w: Double, at: Int = 0) {
    this[at] = x.toFloat()
    this[at + 1] = y.toFloat()
    this[at + 2] = z.toFloat()
    this[at + 3] = w.toFloat()
}
