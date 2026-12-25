package n7.bondcast.faces

/** Хмельное лицо. Пока не перенесено: показывает кадр камеры. */
internal class TipsyArt(isLight: Boolean, gpu: ArtGpu, programs: TipsyPrograms = TipsyPrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (TipsyTimeline.LENGTH_S * 1e9).toLong()

    private val copy = built(programs.copy)

    override suspend fun SequenceScope<Unit>.prepareSteady() = Unit

    override suspend fun SequenceScope<Unit>.prepareSized() = Unit

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = Unit

    override fun paint(frame: ArtFrame, t: Double, dt: Double) = gpu.drawCamera(copy, frame)
}
