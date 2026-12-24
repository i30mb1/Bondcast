package n7.bondcast.faces

import n7.bondcast.overlay.ShaderFrame

/** Один показ эффекта шейдером. Всё — в потоке GL, с контекстом OpenGL ES 3.0. */
internal interface FaceArt {
    val lengthNs: Long

    /** Этот видеочип эффект не потянет: [prepare] уже не вернёт true. Наружу ошибок не бросаем — на этом потоке живёт эфир. */
    val isBroken: Boolean

    /**
     * Собрать очередную часть: программы, текстуры. Зовут каждый кадр, true — можно рисовать: собрать всё сразу — это пропущенные кадры эфира.
     * Сменился размер — посреди показа тоже ненадолго вернёт false.
     */
    fun prepare(width: Int, height: Int): Boolean

    /** Сначала, без остатков прошлого показа. */
    fun restart()

    /** Кадр с эффектом — в [ShaderFrame.target]. @param passedNs от начала показа. */
    fun draw(frame: ShaderFrame, faces: List<ArtFace>, passedNs: Long)

    fun release()
}
