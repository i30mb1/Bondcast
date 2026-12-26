package n7.bondcast.faces

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.NSProcessInfo
import platform.Metal.MTLBlendFactorBlendAlpha
import platform.Metal.MTLBlendFactorOne
import platform.Metal.MTLBlendFactorOneMinusBlendAlpha
import platform.Metal.MTLBlendFactorOneMinusSourceAlpha
import platform.Metal.MTLBlendFactorOneMinusSourceColor
import platform.Metal.MTLBlendFactorSourceAlpha
import platform.Metal.MTLBlendFactorZero
import platform.Metal.MTLBlendOperationAdd
import platform.Metal.MTLBlendOperationMax
import platform.Metal.MTLCommandQueueProtocol
import platform.Metal.MTLCompareFunctionAlways
import platform.Metal.MTLCompareFunctionLess
import platform.Metal.MTLCompileOptions
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLDepthStencilDescriptor
import platform.Metal.MTLDepthStencilStateProtocol
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLFunctionProtocol
import platform.Metal.MTLLanguageVersion2_3
import platform.Metal.MTLLibraryProtocol
import platform.Metal.MTLPixelFormat
import platform.Metal.MTLPixelFormatDepth32Float
import platform.Metal.MTLRenderPipelineColorAttachmentDescriptor
import platform.Metal.MTLRenderPipelineDescriptor
import platform.Metal.MTLRenderPipelineStateProtocol
import platform.Metal.MTLSamplerAddressModeClampToEdge
import platform.Metal.MTLSamplerAddressModeRepeat
import platform.Metal.MTLSamplerDescriptor
import platform.Metal.MTLSamplerMinMagFilterLinear
import platform.Metal.MTLSamplerMipFilterLinear
import platform.Metal.MTLSamplerMipFilterNotMipmapped
import platform.Metal.MTLSamplerStateProtocol
import platform.Metal.MTLStorageModeMemoryless
import platform.Metal.MTLStorageModePrivate
import platform.Metal.MTLTextureDescriptor
import platform.Metal.MTLTextureProtocol
import platform.Metal.MTLTextureType2DMultisample
import platform.Metal.MTLTextureUsage
import platform.Metal.MTLTextureUsageRenderTarget
import platform.Metal.MTLVertexDescriptor
import platform.Metal.MTLVertexFormatFloat2
import platform.Metal.MTLVertexFormatFloat3
import platform.Metal.MTLVertexFormatFloat4
import platform.Metal.MTLVertexStepFunctionPerInstance
import platform.Metal.MTLVertexStepFunctionPerVertex
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_attr_make_with_qos_class
import platform.darwin.dispatch_queue_create
import platform.posix.QOS_CLASS_USER_INITIATED
import kotlin.concurrent.Volatile

/** Видеочип: очередь команд, выборки и собранные программы. Один на приложение и до его конца. */
@OptIn(ExperimentalForeignApi::class)
internal class MetalChip private constructor(val device: MTLDeviceProtocol, val queue: MTLCommandQueueProtocol) {

    val pipelines = MetalPipelines(device)

    private val samplers = List(4) { newSampler(isMipmapped = it and 1 != 0, isRepeated = it and 2 != 0) }

    /** @param isRepeated за краем — повтор, а не крайняя точка. */
    fun sampler(isMipmapped: Boolean, isRepeated: Boolean): MTLSamplerStateProtocol =
        samplers[(if (isMipmapped) 1 else 0) + (if (isRepeated) 2 else 0)]

    val edge = sampler(isMipmapped = false, isRepeated = false)

    private fun newSampler(isMipmapped: Boolean, isRepeated: Boolean): MTLSamplerStateProtocol {
        val descriptor = MTLSamplerDescriptor()
        val address = if (isRepeated) MTLSamplerAddressModeRepeat else MTLSamplerAddressModeClampToEdge
        descriptor.sAddressMode = address
        descriptor.tAddressMode = address
        descriptor.minFilter = MTLSamplerMinMagFilterLinear
        descriptor.magFilter = MTLSamplerMinMagFilterLinear
        descriptor.mipFilter = if (isMipmapped) MTLSamplerMipFilterLinear else MTLSamplerMipFilterNotMipmapped
        return checkNotNull(device.newSamplerStateWithDescriptor(descriptor)) { "выборка не создалась" }
    }

    /** Рисовать только то, что ближе уже нарисованного. */
    val nearest = depth(isNearest = true)

    /** Глубину не смотреть и не менять. */
    val anyDepth = depth(isNearest = false)

    private fun depth(isNearest: Boolean): MTLDepthStencilStateProtocol {
        val descriptor = MTLDepthStencilDescriptor()
        descriptor.depthCompareFunction = if (isNearest) MTLCompareFunctionLess else MTLCompareFunctionAlways
        descriptor.depthWriteEnabled = isNearest
        return checkNotNull(device.newDepthStencilStateWithDescriptor(descriptor)) { "глубина не создалась" }
    }

    /** Картинка в видеопамяти: процессору она не видна. @param levels сколько всего копий, считая полную. */
    fun texture(name: String, format: MTLPixelFormat, width: Int, height: Int, usage: MTLTextureUsage, levels: Int = 1): MTLTextureProtocol {
        val descriptor = MTLTextureDescriptor.texture2DDescriptorWithPixelFormat(format, width.convert(), height.convert(), mipmapped = false)
        descriptor.mipmapLevelCount = levels.convert()
        descriptor.usage = usage
        descriptor.storageMode = MTLStorageModePrivate
        return checkNotNull(device.newTextureWithDescriptor(descriptor)) { "$name: нет памяти под $width×$height" }.also { it.label = name }
    }

    /** Нужное только внутри прохода: глубина и пробы. @param samples проб на точку. */
    fun passing(name: String, format: MTLPixelFormat, width: Int, height: Int, samples: Int): MTLTextureProtocol {
        val descriptor = MTLTextureDescriptor.texture2DDescriptorWithPixelFormat(format, width.convert(), height.convert(), mipmapped = false)
        if (samples > 1) descriptor.textureType = MTLTextureType2DMultisample
        descriptor.sampleCount = samples.convert()
        descriptor.usage = MTLTextureUsageRenderTarget
        // в память приложения проход её не выносит, и места там не нужно; симулятор так не умеет
        descriptor.storageMode = if (isSimulator) MTLStorageModePrivate else MTLStorageModeMemoryless
        return checkNotNull(device.newTextureWithDescriptor(descriptor)) { "$name: нет памяти под $width×$height" }.also { it.label = name }
    }

    private val isSimulator = NSProcessInfo.processInfo.environment.containsKey("SIMULATOR_UDID")

    companion object {
        /** Умеет любой чип. */
        val DEPTH = MTLPixelFormatDepth32Float

        /** Столько проб тоже умеет любой. */
        const val SAMPLES = 4

        /** null — Metal нет: так бывает у незагруженного симулятора. */
        fun create(): MetalChip? {
            val device = MTLCreateSystemDefaultDevice() ?: return null
            return MetalChip(device, device.newCommandQueue() ?: return null)
        }
    }
}

/** Собирается в стороне. */
internal class MetalPipeline {
    @Volatile
    private var result: Result<MTLRenderPipelineStateProtocol>? = null

    /** Собралась или сломалась. */
    val isReady: Boolean get() = result != null

    val isBroken: Boolean get() = result?.isFailure == true

    /** @throws Throwable не собралась. */
    fun state(): MTLRenderPipelineStateProtocol = checkNotNull(result) { "программа ещё собирается" }.getOrThrow()

    fun put(result: Result<MTLRenderPipelineStateProtocol>) {
        this.result = result
    }
}

/**
 * Собранные программы. Первый раз на это уходят сотни миллисекунд, поэтому собираем в стороне от кадра и помним до конца приложения:
 * второй показ начинается сразу.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class MetalPipelines(private val device: MTLDeviceProtocol) {

    /** Ступень по содержанию: у разных эффектов бывают одинаковые. Вход обязателен: у [CameraShaders] в одном тексте их четыре. */
    private data class Entry(val text: String, val name: String)

    /** Всё, от чего зависит собранное. */
    private data class Key(
        val vertex: Entry,
        val fragment: Entry,
        val formats: List<MTLPixelFormat>,
        val blend: ArtBlend,
        val vertices: List<Int>,
        val isCopied: Boolean,
        val hasDepth: Boolean,
        val isSmooth: Boolean,
    )

    private val functions = HashMap<Entry, Lazy<MTLFunctionProtocol>>()
    private val pipelines = HashMap<Key, MetalPipeline>()

    /** Две, а не по одной на программу: рядом идёт эфир. */
    private val queues = List(2) {
        dispatch_queue_create("n7.bondcast.faces.metal$it", dispatch_queue_attr_make_with_qos_class(null, QOS_CLASS_USER_INITIATED, 0))
    }
    private var turn = 0

    /**
     * Зовут из одного потока. Прошлая сборка годится и другому показу, и другому виду: общего у них больше половины.
     *
     * @param vertices см. [ProgramSpec.vertices]
     */
    fun submit(
        vertex: MetalStage,
        fragment: MetalStage,
        formats: List<MTLPixelFormat>,
        blend: ArtBlend = ArtBlend.NONE,
        vertices: List<Int> = emptyList(),
        isCopied: Boolean = false,
        hasDepth: Boolean = false,
        isSmooth: Boolean = false,
    ): MetalPipeline {
        val key = Key(vertex.key, fragment.key, formats, blend, vertices, isCopied, hasDepth, isSmooth)
        // сорвавшуюся не помним: со второго раза может и собраться
        pipelines[key]?.takeUnless { it.isBroken }?.let { return it }
        val pipeline = MetalPipeline()
        pipelines[key] = pipeline
        val first = function(vertex)
        val second = function(fragment)
        dispatch_async(queues[turn++ % queues.size]) {
            autoreleasepool {
                pipeline.put(runCatching { build(first.value, second.value, vertex.attributes, key) })
            }
        }
        return pipeline
    }

    private val MetalStage.key get() = Entry(text, entry)

    private fun function(stage: MetalStage) = functions.getOrPut(stage.key) {
        lazy { checkNotNull(compile(stage).newFunctionWithName(stage.entry)) { "нет функции ${stage.entry}" } }
    }

    private fun compile(stage: MetalStage): MTLLibraryProtocol = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val options = MTLCompileOptions().apply { languageVersion = MTLLanguageVersion2_3 }
        checkNotNull(device.newLibraryWithSource(stage.text, options, error.ptr)) { "${stage.entry}: ${error.value?.localizedDescription}" }
    }

    private fun build(
        vertex: MTLFunctionProtocol,
        fragment: MTLFunctionProtocol,
        attributes: List<MetalAttribute>,
        key: Key,
    ): MTLRenderPipelineStateProtocol = memScoped {
        val descriptor = MTLRenderPipelineDescriptor()
        descriptor.label = fragment.name
        descriptor.vertexFunction = vertex
        descriptor.fragmentFunction = fragment
        for ((i, format) in key.formats.withIndex()) descriptor.colorAttachments.objectAtIndexedSubscript(i.convert()).run {
            pixelFormat = format
            mix(key.blend)
        }
        if (key.isSmooth) descriptor.rasterSampleCount = MetalChip.SAMPLES.convert()
        if (key.hasDepth) descriptor.depthAttachmentPixelFormat = MetalChip.DEPTH
        if (attributes.isNotEmpty()) descriptor.vertexDescriptor = layout(attributes, key.vertices, key.isCopied)
        val error = alloc<ObjCObjectVar<NSError?>>()
        checkNotNull(device.newRenderPipelineStateWithDescriptor(descriptor, error.ptr)) { "${fragment.name}: ${error.value?.localizedDescription}" }
    }

    private fun MTLRenderPipelineColorAttachmentDescriptor.mix(blend: ArtBlend) {
        if (blend == ArtBlend.NONE) return
        blendingEnabled = true
        val operation = if (blend == ArtBlend.MAX) MTLBlendOperationMax else MTLBlendOperationAdd
        rgbBlendOperation = operation
        alphaBlendOperation = operation
        when (blend) {
            ArtBlend.MIX -> {
                sourceRGBBlendFactor = MTLBlendFactorBlendAlpha
                sourceAlphaBlendFactor = MTLBlendFactorBlendAlpha
                destinationRGBBlendFactor = MTLBlendFactorOneMinusBlendAlpha
                destinationAlphaBlendFactor = MTLBlendFactorOneMinusBlendAlpha
            }
            ArtBlend.OVER -> {
                sourceRGBBlendFactor = MTLBlendFactorSourceAlpha
                sourceAlphaBlendFactor = MTLBlendFactorZero
                destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha
                destinationAlphaBlendFactor = MTLBlendFactorOne
            }
            ArtBlend.PAINT -> {
                sourceRGBBlendFactor = MTLBlendFactorOne
                sourceAlphaBlendFactor = MTLBlendFactorOne
                destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha
                destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha
            }
            ArtBlend.LAYER, ArtBlend.GLOW -> {
                sourceRGBBlendFactor = MTLBlendFactorOne
                sourceAlphaBlendFactor = MTLBlendFactorZero
                destinationRGBBlendFactor = if (blend == ArtBlend.GLOW) MTLBlendFactorOneMinusSourceColor else MTLBlendFactorOneMinusSourceAlpha
                destinationAlphaBlendFactor = MTLBlendFactorOne
            }
            else -> {
                sourceRGBBlendFactor = MTLBlendFactorOne
                sourceAlphaBlendFactor = MTLBlendFactorOne
                destinationRGBBlendFactor = MTLBlendFactorOne
                destinationAlphaBlendFactor = MTLBlendFactorOne
            }
        }
    }

    /** Запись в потоке бывает длиннее того, что читает программа, поэтому её длина — из [vertices]. */
    private fun layout(attributes: List<MetalAttribute>, vertices: List<Int>, isCopied: Boolean): MTLVertexDescriptor {
        val descriptor = MTLVertexDescriptor()
        var place = 0
        for (attribute in attributes) {
            descriptor.attributes.objectAtIndexedSubscript(attribute.index.convert()).run {
                format = when (attribute.size) {
                    2 -> MTLVertexFormatFloat2
                    3 -> MTLVertexFormatFloat3
                    4 -> MTLVertexFormatFloat4
                    else -> error("${attribute.name}: чисел ${attribute.size}")
                }
                offset = place.convert()
                bufferIndex = MetalStage.VERTEX_BUFFER.convert()
            }
            place += attribute.size * Float.SIZE_BYTES
        }
        descriptor.layouts.objectAtIndexedSubscript(MetalStage.VERTEX_BUFFER.convert()).run {
            stride = (vertices.sum() * Float.SIZE_BYTES).convert()
            stepFunction = if (isCopied) MTLVertexStepFunctionPerInstance else MTLVertexStepFunctionPerVertex
        }
        return descriptor
    }
}
