package n7.bondcast.faces

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.cValue
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.Accelerate.vImageConvert_PlanarFtoPlanar16F
import platform.Accelerate.vImage_Buffer
import platform.Metal.MTLBufferProtocol
import platform.Metal.MTLClearColorMake
import platform.Metal.MTLCommandBufferProtocol
import platform.Metal.MTLCommandBufferStatusError
import platform.Metal.MTLCullModeBack
import platform.Metal.MTLCullModeNone
import platform.Metal.MTLIndexTypeUInt16
import platform.Metal.MTLLoadActionClear
import platform.Metal.MTLLoadActionDontCare
import platform.Metal.MTLLoadActionLoad
import platform.Metal.MTLOriginMake
import platform.Metal.MTLPixelFormat
import platform.Metal.MTLPixelFormatRGBA16Float
import platform.Metal.MTLPixelFormatRGBA8Unorm
import platform.Metal.MTLPrimitiveTypeTriangle
import platform.Metal.MTLPrimitiveTypeTriangleStrip
import platform.Metal.MTLRenderCommandEncoderProtocol
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLRenderPipelineStateProtocol
import platform.Metal.MTLResourceStorageModeShared
import platform.Metal.MTLSamplerStateProtocol
import platform.Metal.MTLScissorRect
import platform.Metal.MTLSizeMake
import platform.Metal.MTLStoreActionDontCare
import platform.Metal.MTLStoreActionMultisampleResolve
import platform.Metal.MTLStoreActionStore
import platform.Metal.MTLTextureProtocol
import platform.Metal.MTLTextureUsageRenderTarget
import platform.Metal.MTLTextureUsageShaderRead
import platform.Metal.MTLWindingCounterClockwise
import platform.posix.memcpy

/** Картинка и как из неё читать: в Metal это порознь. */
internal open class MetalTexture(val texture: MTLTextureProtocol, val sampler: MTLSamplerStateProtocol) : ArtTexture

/** Кадр эфира. Эффект рисует его в RGB, см. [MetalScreen]. */
internal interface MetalOutput : ArtSurface

/** Куда рисовать кадр эфира. */
internal fun interface MetalScreen {
    fun open(output: MetalOutput): MTLTextureProtocol
}

/**
 * Проходы эффекта на Metal. Строки снизу вверх: переворот уже в текстах вершин, поэтому вырез и точки идут как есть.
 *
 * @param frame буфер команд нынешнего кадра
 * @param extra что ещё должно собраться до первого кадра, кроме программ эффекта
 */
@OptIn(ExperimentalForeignApi::class)
internal class MetalArtGpu(
    private val chip: MetalChip,
    private val frame: MetalCommands,
    private val screen: MetalScreen,
    private val extra: List<MetalPipeline>,
) : ArtGpu {

    /** Сборка идёт вне кадра и своими командами: кадр её не ждёт. */
    private val aside = MetalCommands(chip.queue)
    private var lastAside: MTLCommandBufferProtocol? = null
    private val vertices = VertexRing(chip.device)
    private val targets = ArrayList<Target>()
    private var zeros: MTLBufferProtocol? = null

    private var pass: MTLRenderCommandEncoderProtocol? = null
    private var opened: ArtSurface? = null
    private var used: Program? = null

    override val name: String get() = chip.device.name
    override val buildsAside: Boolean get() = true

    // ---------- сборка

    /** Рисовать и складывать в половинной точности умеет любой чип, на который встаёт приложение. */
    override fun start() = Unit

    override fun portion(work: () -> Boolean): Boolean {
        lastAside?.let { check(it.status != MTLCommandBufferStatusError) { "видеочип отказал: ${it.error?.localizedDescription}" } }
        try {
            return work().also { aside.send()?.let { sent -> lastAside = sent } }
        } finally {
            // сорвалось — недоделанное не нужно
            aside.drop()
        }
    }

    override fun program(spec: ProgramSpec): ArtProgram = Program(spec)

    override fun target(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean, hasDepth: Boolean, isRepeated: Boolean,
        isSmooth: Boolean,
    ): ArtTarget {
        val usage = MTLTextureUsageRenderTarget or MTLTextureUsageShaderRead
        val sampler = chip.sampler(isMipmapped, isRepeated)
        val levels = if (isMipmapped) 32 - maxOf(width, height).countLeadingZeroBits() else 1
        val parts = formats.map { MetalTexture(chip.texture(name, it.metal, width, height, usage, levels), sampler) }
        fun once(format: MTLPixelFormat) = chip.passing(name, format, width, height, if (isSmooth) MetalChip.SAMPLES else 1)
        val depth = if (hasDepth) once(MetalChip.DEPTH) else null
        val target = Target(width, height, parts, depth, if (isSmooth) formats.map { once(it.metal) } else emptyList())
        targets += target
        aside.draw(passInto(target.parts.map { it.texture }, target, ArtStart.Clear()))
        aside.close()
        return target
    }

    override fun texture(side: Int, levels: List<FloatArray>): ArtTexture {
        val texture = chip.texture("noise", MTLPixelFormatRGBA16Float, side, side, MTLTextureUsageShaderRead, levels.size)
        for ((level, numbers) in levels.withIndex()) load(texture, level, side shr level, side shr level, numbers)
        return MetalTexture(texture, chip.sampler(isMipmapped = true, isRepeated = true))
    }

    override fun table(name: String, width: Int, height: Int, points: FloatArray): ArtTexture {
        val texture = chip.texture(name, MTLPixelFormatRGBA16Float, width, height, MTLTextureUsageShaderRead)
        load(texture, level = 0, width, height, points)
        return MetalTexture(texture, chip.sampler(isMipmapped = false, isRepeated = false))
    }

    override fun picture(name: String, width: Int, height: Int, pixels: ByteArray, levels: Int): ArtTexture {
        val texture = chip.texture(name, MTLPixelFormatRGBA8Unorm, width, height, MTLTextureUsageShaderRead, levels)
        val row = aligned(width * BYTE_POINT)
        val buffer = buffer(row * height)
        pixels.usePinned { from ->
            val to = checkNotNull(buffer.contents()).reinterpret<ByteVar>()
            for (y in 0 until height) memcpy(to + y.toLong() * row, from.addressOf(y * width * BYTE_POINT), (width * BYTE_POINT).convert())
        }
        copy(buffer, row, texture, level = 0, width, height)
        if (levels > 1) aside.copy { generateMipmapsForTexture(texture) }
        return MetalTexture(texture, chip.sampler(isMipmapped = levels > 1, isRepeated = false))
    }

    /** Числа обычной точности — в картинку половинной. */
    private fun load(texture: MTLTextureProtocol, level: Int, width: Int, height: Int, points: FloatArray) {
        val row = aligned(width * HALF_POINT)
        val buffer = buffer(row * height)
        points.usePinned { from ->
            memScoped {
                val full = alloc<vImage_Buffer>()
                full.data = from.addressOf(0)
                full.width = (width * 4).convert()
                full.height = height.convert()
                full.rowBytes = (width * 4 * Float.SIZE_BYTES).convert()
                val half = alloc<vImage_Buffer>()
                half.data = buffer.contents()
                half.width = full.width
                half.height = full.height
                half.rowBytes = row.convert()
                check(vImageConvert_PlanarFtoPlanar16F(full.ptr, half.ptr, 0u) == 0L) { "числа не перевелись в половинную точность" }
            }
        }
        copy(buffer, row, texture, level, width, height)
    }

    private fun copy(from: MTLBufferProtocol, row: Int, to: MTLTextureProtocol, level: Int, width: Int, height: Int) = aside.copy {
        copyFromBuffer(
            from, 0u, row.convert(), (row * height).convert(), MTLSizeMake(width.convert(), height.convert(), 1u),
            to, 0u, level.convert(), MTLOriginMake(0u, 0u, 0u),
        )
    }

    private fun buffer(size: Int): MTLBufferProtocol =
        checkNotNull(chip.device.newBufferWithLength(size.convert(), MTLResourceStorageModeShared)) { "нет памяти: $size байт" }

    override fun numbers(triangles: ShortArray): ArtNumbers {
        val size = triangles.size * Short.SIZE_BYTES
        val buffer = buffer(size)
        triangles.usePinned { memcpy(buffer.contents(), it.addressOf(0), size.convert()) }
        return Numbers(buffer, triangles.size)
    }

    override fun strips(stream: VertexStream): ArtVertices = Vertices(stream, isCopied = true, numbers = null)

    override fun triangles(stream: VertexStream, numbers: ArtNumbers?): ArtVertices =
        Vertices(stream, isCopied = false, numbers = numbers as Numbers?)

    override fun mesh(stream: VertexStream, numbers: ArtNumbers): ArtVertices {
        val size = stream.count * stream.stride * Float.SIZE_BYTES
        val steady = buffer(size)
        stream.data.raw.usePinned { memcpy(steady.contents(), it.addressOf(0), size.convert()) }
        return Vertices(stream, isCopied = false, numbers = numbers as Numbers, steady)
    }

    override fun release(target: ArtTarget) {
        targets.remove(target)
    }

    /** Память вернётся, когда забудут и сам эффект: в Kotlin её отдаёт сборщик мусора. */
    override fun release() {
        aside.drop()
        targets.clear()
        zeros = null
    }

    // ---------- кадр

    override fun begin() = vertices.next()

    override fun end() = close()

    private fun close() {
        frame.close()
        pass = null
        opened = null
        used = null
    }

    override fun open(surface: ArtSurface, start: ArtStart) {
        close()
        val textures = when (surface) {
            is Target -> surface.parts.map { it.texture }
            is MetalOutput -> listOf(screen.open(surface))
            else -> error("чужая картинка")
        }
        pass = frame.draw(passInto(textures, surface as? Target, start))
        opened = surface
    }

    private fun passInto(textures: List<MTLTextureProtocol>, target: Target?, start: ArtStart): MTLRenderPassDescriptor {
        val descriptor = MTLRenderPassDescriptor()
        val depth = target?.depth
        val samples = target?.samples.orEmpty()
        if (depth != null) descriptor.depthAttachment.run {
            texture = depth
            loadAction = MTLLoadActionClear
            clearDepth = 1.0
            // после прохода не нужна: в память чип её не выносит
            storeAction = MTLStoreActionDontCare
        }
        for ((i, into) in textures.withIndex()) descriptor.colorAttachments.objectAtIndexedSubscript(i.convert()).run {
            if (samples.isEmpty()) {
                texture = into
                storeAction = MTLStoreActionStore
            } else {
                texture = samples[i]
                resolveTexture = into
                storeAction = MTLStoreActionMultisampleResolve
            }
            loadAction = when (start) {
                ArtStart.Keep -> MTLLoadActionLoad
                ArtStart.Overwrite -> MTLLoadActionDontCare
                is ArtStart.Clear -> {
                    clearColor = start.color.let { MTLClearColorMake(it[0].toDouble(), it[1].toDouble(), it[2].toDouble(), it[3].toDouble()) }
                    MTLLoadActionClear
                }
            }
        }
        return descriptor
    }

    /** Копией нулей: очистка в начале прохода стёрла бы всё, а рисовать нули — ещё одна программа. */
    override fun clear(target: ArtTarget, cut: IntArray) {
        close()
        val row = aligned(cut[2] * HALF_POINT)
        val size = row * cut[3]
        // свежий буфер Metal отдаёт в нулях
        val nothing = zeros?.takeIf { it.length.toInt() >= size } ?: buffer(size).also { zeros = it }
        frame.copy {
            for (part in (target as Target).parts) copyFromBuffer(
                nothing, 0u, row.convert(), size.convert(), MTLSizeMake(cut[2].convert(), cut[3].convert(), 1u),
                part.texture, 0u, 0u, MTLOriginMake(cut[0].convert(), cut[1].convert(), 0u),
            )
        }
    }

    override fun use(program: ArtProgram, share: Float) {
        program as Program
        val pass = checkNotNull(pass) { "проход не открыт" }
        pass.setRenderPipelineState(program.state())
        if (program.spec.blend == ArtBlend.MIX) pass.setBlendColorRed(0f, 0f, 0f, share)
        if (program.spec.depth != ArtDepth.NONE) pass.setDepthStencilState(if (program.spec.depth == ArtDepth.NEAREST) chip.nearest else chip.anyDepth)
        pass.setCullMode(if (program.spec.isOneSided) MTLCullModeBack else MTLCullModeNone)
        // переворот в текстах вершин меняет обход: по часовой у GL — против часовой у Metal
        pass.setFrontFacingWinding(MTLWindingCounterClockwise)
        used = program
    }

    override fun drawFull(cut: IntArray?) {
        val pass = ready()
        if (cut == null) return pass.drawPrimitives(MTLPrimitiveTypeTriangle, 0u, 3u)
        pass.cut(cut[0], cut[1], cut[2], cut[3])
        pass.drawPrimitives(MTLPrimitiveTypeTriangle, 0u, 3u)
        checkNotNull(opened).let { pass.cut(0, 0, it.width, it.height) }
    }

    private fun MTLRenderCommandEncoderProtocol.cut(left: Int, bottom: Int, wide: Int, high: Int) = setScissorRect(
        cValue<MTLScissorRect> {
            x = left.convert()
            y = bottom.convert()
            width = wide.convert()
            height = high.convert()
        },
    )

    override fun draw(vertices: ArtVertices) {
        vertices as Vertices
        val stream = vertices.stream
        if (stream.count == 0) return
        val pass = ready()
        val buffer = vertices.steady ?: this.vertices.put(stream.data.raw, stream.count * stream.stride)
        val offset = if (vertices.steady == null) this.vertices.offset else 0
        pass.setVertexBuffer(buffer, offset.convert(), MetalStage.VERTEX_BUFFER.convert())
        val numbers = vertices.numbers
        when {
            vertices.isCopied -> pass.drawPrimitives(MTLPrimitiveTypeTriangleStrip, 0u, 4u, stream.count.convert())
            numbers == null -> pass.drawPrimitives(MTLPrimitiveTypeTriangle, 0u, stream.count.convert())
            else -> pass.drawIndexedPrimitives(MTLPrimitiveTypeTriangle, numbers.count.convert(), MTLIndexTypeUInt16, numbers.buffer, 0u)
        }
    }

    /** Проход, в который уже отданы числа программы. */
    private fun ready(): MTLRenderCommandEncoderProtocol {
        val pass = checkNotNull(pass) { "проход не открыт" }
        checkNotNull(used) { "программа не выбрана" }.send(pass)
        return pass
    }

    override fun buildMipmaps(target: ArtTarget) {
        close()
        frame.copy { for (part in (target as Target).parts) generateMipmapsForTexture(part.texture) }
    }

    // ---------- части

    private class Target(
        override val width: Int, override val height: Int, val parts: List<MetalTexture>, val depth: MTLTextureProtocol?,
        /** Сюда рисует сглаженная, в [parts] пробы сводит конец прохода. */
        val samples: List<MTLTextureProtocol>,
    ) : ArtTarget {
        override val texture: MetalTexture get() = parts[0]
        override val second: MetalTexture get() = parts[1]
    }

    private class Numbers(val buffer: MTLBufferProtocol, val count: Int) : ArtNumbers

    /** @param steady вершины, которые не меняются; null — их берём из [stream] при каждом рисовании. */
    private class Vertices(
        val stream: VertexStream, val isCopied: Boolean, val numbers: Numbers?, val steady: MTLBufferProtocol? = null,
    ) : ArtVertices

    private inner class Program(val spec: ProgramSpec) : ArtProgram {

        private val metal = spec.metal()
        private val inVertex = MetalBlock(metal.vertex)
        private val inFragment = MetalBlock(metal.fragment)
        private var pipeline: MetalPipeline? = null
        private var state: MTLRenderPipelineStateProtocol? = null

        fun state() = checkNotNull(state) { "${spec.name} не собрана" }

        override fun submit() {
            pipeline = chip.pipelines.submit(
                metal.vertex, metal.fragment, spec.into.map { it.metal }, spec.blend, spec.vertices, spec.isCopied, spec.depth != ArtDepth.NONE,
                spec.isSmooth,
            )
        }

        override val isReady: Boolean get() = pipeline?.isReady == true && extra.all { it.isReady }

        override fun finish() {
            extra.forEach { it.state() }
            state = checkNotNull(pipeline) { "${spec.name} не собирали" }.state()
        }

        /** Числа копируются в команды: поменять их потом можно не трогая нарисованного. */
        fun send(pass: MTLRenderCommandEncoderProtocol) {
            val place = MetalStage.NUMBERS_BUFFER
            inVertex.send { bytes, size -> pass.setVertexBytes(bytes, size, place.convert()) }
            inFragment.send { bytes, size -> pass.setFragmentBytes(bytes, size, place.convert()) }
        }

        private inline fun put(name: String, count: Int, bits: (Int) -> Int) {
            inVertex.put(name, count, bits)
            inFragment.put(name, count, bits)
        }

        override fun set(name: String, value: Int) = put(name, 1) { value }
        override fun set(name: String, value: Float) = put(name, 1) { value.toRawBits() }
        override fun set(name: String, x: Float, y: Float) = put(name, 2) { (if (it == 0) x else y).toRawBits() }
        override fun set(name: String, x: Float, y: Float, z: Float) =
            put(name, 3) { (if (it == 0) x else if (it == 1) y else z).toRawBits() }
        override fun set(name: String, x: Float, y: Float, z: Float, w: Float) =
            put(name, 4) { (if (it == 0) x else if (it == 1) y else if (it == 2) z else w).toRawBits() }
        override fun set(name: String, values: IntArray) = put(name, values.size) { values[it] }
        override fun set2(name: String, values: FloatArray) = put(name, values.size) { values[it].toRawBits() }
        override fun set3(name: String, values: FloatArray) = put(name, values.size) { values[it].toRawBits() }
        override fun set4(name: String, values: FloatArray) = put(name, values.size) { values[it].toRawBits() }

        override fun set(name: String, texture: ArtTexture) {
            texture as MetalTexture
            val pass = checkNotNull(pass) { "проход не открыт" }
            metal.vertex.textures[name]?.let {
                pass.setVertexTexture(texture.texture, it.convert())
                pass.setVertexSamplerState(texture.sampler, metal.vertex.samplers.getValue(name).convert())
            }
            metal.fragment.textures[name]?.let {
                pass.setFragmentTexture(texture.texture, it.convert())
                pass.setFragmentSamplerState(texture.sampler, metal.fragment.samplers.getValue(name).convert())
            }
        }
    }

    companion object {
        /** Байт в точке половинной точности — самой большой из наших. */
        private const val HALF_POINT = 8
        private const val BYTE_POINT = 4

        /** Строка копии: симулятору нужна кратная 256. */
        fun aligned(bytes: Int): Int = (bytes + 255) / 256 * 256

        /** Кадр эфира переводит в NV12 уже [MetalShowGpu]. */
        private val ArtFormat.metal: MTLPixelFormat
            get() = if (this == ArtFormat.HALF) MTLPixelFormatRGBA16Float else MTLPixelFormatRGBA8Unorm
    }
}

/** Блок чисел одной части программы, как он лежит у Metal. */
@OptIn(ExperimentalForeignApi::class)
internal class MetalBlock(private val stage: MetalStage) {

    val words = IntArray(stage.size / Int.SIZE_BYTES)

    /** Числа по порядку; между элементами массива у Metal бывает пустое место. Имени в этой части может и не быть. */
    inline fun put(name: String, count: Int, bits: (Int) -> Int) {
        val place = stage.numbers[name] ?: return
        for (i in 0 until minOf(count, place.size * place.count)) {
            words[(place.offset + i / place.size * place.stride) / Int.SIZE_BYTES + i % place.size] = bits(i)
        }
    }

    inline fun send(to: (CPointer<*>, ULong) -> Unit) {
        if (words.isEmpty()) return
        words.usePinned { to(it.addressOf(0), stage.size.convert()) }
    }
}
