package n7.bondcast.faces

/** Злость. Пока не перенесено: показывает кадр камеры. */
internal class RageArt(isLight: Boolean, gpu: ArtGpu, programs: RagePrograms = RagePrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (RageTimeline.LENGTH_S * 1e9).toLong()

    private val copy = built(programs.copy)

    override suspend fun SequenceScope<Unit>.prepareSteady() = Unit

    override suspend fun SequenceScope<Unit>.prepareSized() = Unit

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = Unit

    override fun paint(frame: ArtFrame, t: Double, dt: Double) = gpu.drawCamera(copy, frame)
}
