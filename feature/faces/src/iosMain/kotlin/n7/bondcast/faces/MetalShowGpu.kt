package n7.bondcast.faces

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferRef
import platform.Metal.MTLLoadActionDontCare
import platform.Metal.MTLPixelFormatR8Unorm
import platform.Metal.MTLPixelFormatRG8Unorm
import platform.Metal.MTLPixelFormatRGBA8Unorm
import platform.Metal.MTLPrimitiveTypeTriangle
import platform.Metal.MTLRenderCommandEncoderProtocol
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLStoreActionStore
import platform.Metal.MTLTextureProtocol
import platform.Metal.MTLTextureUsageRenderTarget
import platform.Metal.MTLTextureUsageShaderRead
import kotlin.time.Duration

/** Кадр камеры, как он пришёл: он же и вход, и то, что уйдёт в эфир. Живёт до конца вызова. */
@OptIn(ExperimentalForeignApi::class)
internal class CameraFrame(val buffer: CVPixelBufferRef) : ArtTexture, MetalOutput {
    override val width: Int = CVPixelBufferGetWidth(buffer).toInt()
    override val height: Int = CVPixelBufferGetHeight(buffer).toInt()

    /** null — формат не умеем. */
    val colors: CameraColors? = CameraColors.of(buffer)
}

/** Придержанный кадр в RGB для эффекта, а для копии точка в точку — его [planes]. */
private class HeldPicture(rgb: MetalTexture, val planes: CameraPlanes) : MetalTexture(rgb.texture, rgb.sampler)

/**
 * Всё для показа на Metal.
 *
 * Кадр камеры трогаем один раз, в самом конце [end], когда чип уже закончил: сорвалось раньше — кадр как был. Ждём чип не дольше [limit]:
 * в этом же потоке идёт звук эфира.
 *
 * @param times сюда — сколько работал чип
 */
@OptIn(ExperimentalForeignApi::class)
internal class MetalShowGpu(
    private val chip: MetalChip,
    private val model: FaceModel<Unit>,
    private val sight: FaceSight,
    private val limit: Duration,
    private val times: FrameTimes,
) : ShowGpu {

    private val commands = MetalCommands(chip.queue)
    private var sized: Sized? = null

    /** Первый кадр эффекта чип рисует дольше: всё заводит. Ждём его с запасом, иначе показ сорвался бы, не начавшись. */
    private var isWarm = false

    /** Кого рисовали в этом кадре; null — никого, чипу делать нечего. */
    private var drawn: CameraFrame? = null

    private val toRgb = camera(CameraShaders.toRgb, MTLPixelFormatRGBA8Unorm)
    private val toLuma = camera(CameraShaders.toLuma, MTLPixelFormatR8Unorm)
    private val toChroma = camera(CameraShaders.toChroma, MTLPixelFormatRG8Unorm)
    private val passes = listOf(toRgb, toLuma, toChroma)

    /** Собралось ли то, без чего кадр не перевести. */
    val isReady: Boolean get() = passes.all { it.isReady }

    private fun camera(stage: MetalStage, format: ULong) = chip.pipelines.submit(CameraShaders.vertex, stage, listOf(format))

    override val slots = Slots()
    override val pace: GpuPace get() = NoPace

    override fun shoot(frame: ArtFrame) {
        val camera = frame.picture as CameraFrame
        checkNotNull(camera.colors) { "формат кадра камеры не умеем" }
        // точки приходят сразу в пикселях кадра
        model.offer(scale = 1f, frame.timeNs) { if (sight.snap(camera.buffer, frame.timeNs / 1_000_000)) Unit else null }
    }

    override fun art(look: FaceLook, isLight: Boolean): FaceArt {
        isWarm = false
        return VomitArt(look, isLight, MetalArtGpu(chip, commands, screen, extra = passes))
    }

    override fun begin() {
        commands.drop()
        drawn = null
    }

    /** Сюда эффект рисует кадр эфира. */
    val screen = MetalScreen { output ->
        drawn = output as CameraFrame
        checkNotNull(sized) { "кадр ещё не положили" }.now
    }

    override fun end() {
        val into = drawn
        drawn = null
        if (into == null) return commands.drop()
        val sized = checkNotNull(sized)
        val colors = sized.colors
        pass(toLuma, sized.outLuma, colors) { sized.show(this) }
        pass(toChroma, sized.outChroma, colors) { sized.show(this) }
        commands.copy { sized.result.download(this, sized.outLuma, sized.outChroma) }
        times.add(commands.finish(if (isWarm) limit else limit * FIRST))
        isWarm = true
        sized.result.give(into.buffer)
    }

    override fun copy(frame: ArtFrame) {
        val picture = frame.picture
        if (picture is HeldPicture) picture.planes.give((frame.output as CameraFrame).buffer)
        // кадр сорвался: его команды держали бы память до следующего показа
        else commands.drop()
    }

    override fun release() {
        commands.drop()
        drawn = null
        sized = null
    }

    private inline fun pass(
        pipeline: MetalPipeline,
        into: MTLTextureProtocol,
        colors: FloatArray,
        textures: MTLRenderCommandEncoderProtocol.() -> Unit,
    ) {
        val descriptor = MTLRenderPassDescriptor()
        descriptor.colorAttachments.objectAtIndexedSubscript(0u).run {
            texture = into
            loadAction = MTLLoadActionDontCare
            storeAction = MTLStoreActionStore
        }
        commands.draw(descriptor).run {
            setRenderPipelineState(pipeline.state())
            colors.usePinned { setFragmentBytes(it.addressOf(0), (colors.size * Float.SIZE_BYTES).convert(), 0u) }
            setFragmentSamplerState(chip.edge, 0u)
            textures()
            drawPrimitives(MTLPrimitiveTypeTriangle, 0u, 3u)
        }
        commands.close()
    }

    private companion object {
        const val FIRST = 3
    }

    /** Картинки размером с кадр: по одной, потому что показываем за раз один кадр. */
    private inner class Sized(width: Int, height: Int) {
        val inLuma = texture("яркость", MTLPixelFormatR8Unorm, width, height)
        val inChroma = texture("цвет", MTLPixelFormatRG8Unorm, width / 2, height / 2)
        val outLuma = texture("яркость после", MTLPixelFormatR8Unorm, width, height)
        val outChroma = texture("цвет после", MTLPixelFormatRG8Unorm, width / 2, height / 2)
        val was = texture("кадр", MTLPixelFormatRGBA8Unorm, width, height)
        val now = texture("кадр после", MTLPixelFormatRGBA8Unorm, width, height)
        val result = CameraPlanes(chip.device, width, height)

        /** Цвета показанного кадра. */
        var colors = FloatArray(0)

        private fun texture(name: String, format: ULong, width: Int, height: Int) =
            chip.texture(name, format, width, height, MTLTextureUsageRenderTarget or MTLTextureUsageShaderRead)

        fun show(pass: MTLRenderCommandEncoderProtocol) {
            pass.setFragmentTexture(inLuma, CameraShaders.LUMA.convert())
            pass.setFragmentTexture(inChroma, CameraShaders.CHROMA.convert())
            pass.setFragmentTexture(was, CameraShaders.WAS.convert())
            pass.setFragmentTexture(now, CameraShaders.NOW.convert())
        }
    }

    /** Придержанные кадры — как их дала камера: втрое меньше RGB, и вернуть их можно точка в точку. */
    inner class Slots : FrameSlots {

        private val planes = arrayOfNulls<CameraPlanes>(HeldFrames.SLOTS)
        private val colors = arrayOfNulls<CameraColors>(HeldFrames.SLOTS)

        override fun make(slot: Int, width: Int, height: Int) {
            if (sized == null) sized = Sized(width, height)
            planes[slot] = CameraPlanes(chip.device, width, height)
        }

        override fun put(slot: Int, picture: ArtTexture) {
            picture as CameraFrame
            colors[slot] = picture.colors
            checkNotNull(planes[slot]).take(picture.buffer)
        }

        override fun picture(slot: Int): ArtTexture {
            val sized = checkNotNull(sized)
            val planes = checkNotNull(planes[slot])
            sized.colors = checkNotNull(colors[slot]).numbers()
            commands.copy { planes.upload(this, sized.inLuma, sized.inChroma) }
            pass(toRgb, sized.was, sized.colors) {
                setFragmentTexture(sized.inLuma, CameraShaders.LUMA.convert())
                setFragmentTexture(sized.inChroma, CameraShaders.CHROMA.convert())
            }
            return HeldPicture(MetalTexture(sized.was, chip.edge), planes)
        }

        override fun release() {
            planes.fill(null)
            colors.fill(null)
            sized = null
        }
    }
}
