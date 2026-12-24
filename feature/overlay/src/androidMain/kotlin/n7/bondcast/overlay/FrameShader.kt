package n7.bondcast.overlay

/** Кадр камеры в видеопамяти: стоит прямо, как его видит зритель, начало координат снизу слева. */
public class ShaderFrame(
    /** Обычная двумерная текстура, а не поток камеры: её можно читать сколько угодно раз. */
    public val picture: Int,
    /** Куда рисовать весь кадр вместе с эффектом. */
    public val target: Int,
    public val width: Int,
    public val height: Int,
    public val timeNs: Long,
)

/**
 * Эффект, которому нужен сам кадр камеры: преломление, жидкость, искажение лица. Обычному оверлею хватает [StreamOverlay].
 *
 * Всё зовётся в потоке GL с контекстом OpenGL ES 3.0. Своё состояние GL возвращать не нужно: хозяин ставит своё перед каждым проходом.
 */
public interface FrameShader {
    /** Пока `false`, кадр идёт в эфир одним проходом, как без эффектов. */
    public val isActive: Boolean

    public fun draw(frame: ShaderFrame)

    /** Контекст сейчас исчезнет: отпустить текстуры и программы. */
    public fun release()
}
