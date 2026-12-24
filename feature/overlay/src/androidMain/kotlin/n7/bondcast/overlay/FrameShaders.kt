package n7.bondcast.overlay

/** Чей шейдер сейчас меняет кадр камеры. Он один: два рисовали бы каждый поверх чистого кадра. */
public class FrameShaders {
    @Volatile
    public var current: FrameShader? = null
}
