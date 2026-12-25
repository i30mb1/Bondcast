package n7.bondcast.faces

/** Программы вида с нарисованными глазами: всё, что рисует [EyedArt] до кадра. @param rows текст света по лицам, если точек в строке больше обычного */
internal abstract class EyedPrograms(kit: ArtKit, isLight: Boolean, header: String, rows: String = LiveShaders.LIGHT_ROWS) :
    ArtPrograms(kit, isLight, header) {
    val room = room()
    val rows = full("rows", rows, ArtFormat.HALF, ArtBlend.OVER)
    val iris = full("iris", EyeShaders.IRIS, ArtFormat.HALF, ArtBlend.OVER)
    val mirror = spec("mirror", LiveShaders.MIRROR_VERTEX, LiveShaders.MIRROR, HALF)
    val mouth = spec("mouth", LiveShaders.MOUTH_VERTEX, LiveShaders.MOUTH, BYTES, ArtBlend.MAX, MouthMask.PARTS)
}
