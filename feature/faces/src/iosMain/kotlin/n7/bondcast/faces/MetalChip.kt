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
import platform.Metal.MTLBlendFactorBlendAlpha
import platform.Metal.MTLBlendFactorOne
import platform.Metal.MTLBlendFactorOneMinusBlendAlpha
import platform.Metal.MTLBlendFactorOneMinusSourceAlpha
import platform.Metal.MTLBlendFactorSourceAlpha
import platform.Metal.MTLBlendFactorZero
import platform.Metal.MTLBlendOperationAdd
import platform.Metal.MTLBlendOperationMax
import platform.Metal.MTLCommandQueueProtocol
import platform.Metal.MTLCompileOptions
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLFunctionProtocol
import platform.Metal.MTLLanguageVersion2_3
import platform.Metal.MTLLibraryProtocol
import platform.Metal.MTLPixelFormat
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
import platform.Metal.MTLStorageModePrivate
import platform.Metal.MTLTextureDescriptor
import platform.Metal.MTLTextureProtocol
import platform.Metal.MTLTextureUsage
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

    /** За краем — крайняя точка. */
    val edge = sampler(isMipmapped = false, isRepeated = false)
    val edgeWithLevels = sampler(isMipmapped = true, isRepeated = false)
    val repeatWithLevels = sampler(isMipmapped = true, isRepeated = true)

    private fun sampler(isMipmapped: Boolean, isRepeated: Boolean): MTLSamplerStateProtocol {
        val descriptor = MTLSamplerDescriptor()
        val address = if (isRepeated) MTLSamplerAddressModeRepeat else MTLSamplerAddressModeClampToEdge
        descriptor.sAddressMode = address
        descriptor.tAddressMode = address
        descriptor.minFilter = MTLSamplerMinMagFilterLinear
        descriptor.magFilter = MTLSamplerMinMagFilterLinear
        descriptor.mipFilter = if (isMipmapped) MTLSamplerMipFilterLinear else MTLSamplerMipFilterNotMipmapped
        return checkNotNull(device.newSamplerStateWithDescriptor(descriptor)) { "выборка не создалась" }
    }

    /** Картинка в видеопамяти: процессору она не видна. */
    fun texture(name: String, format: MTLPixelFormat, width: Int, height: Int, usage: MTLTextureUsage, isMipmapped: Boolean = false): MTLTextureProtocol {
        val descriptor = MTLTextureDescriptor.texture2DDescriptorWithPixelFormat(format, width.convert(), height.convert(), isMipmapped)
        descriptor.usage = usage
        descriptor.storageMode = MTLStorageModePrivate
        return checkNotNull(device.newTextureWithDescriptor(descriptor)) { "$name: нет памяти под $width×$height" }.also { it.label = name }
    }

    companion object {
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

    /** Всё, от чего зависит собранное. */
    private data class Key(
        val vertex: MetalStage,
        val fragment: MetalStage,
        val formats: List<MTLPixelFormat>,
        val blend: ArtBlend,
        val isCopied: Boolean,
    )

    private val libraries = HashMap<String, Lazy<MTLLibraryProtocol>>()
    private val functions = HashMap<MetalStage, Lazy<MTLFunctionProtocol>>()
    private val pipelines = HashMap<Key, MetalPipeline>()

    /** Две, а не по одной на программу: рядом идёт эфир. */
    private val queues = List(2) {
        dispatch_queue_create("n7.bondcast.faces.metal$it", dispatch_queue_attr_make_with_qos_class(null, QOS_CLASS_USER_INITIATED, 0))
    }
    private var turn = 0

    /** Зовут из одного потока. Прошлая сборка годится и другому показу, и другому виду: общего у них больше половины. */
    fun submit(
        vertex: MetalStage,
        fragment: MetalStage,
        formats: List<MTLPixelFormat>,
        blend: ArtBlend = ArtBlend.NONE,
        isCopied: Boolean = false,
    ): MetalPipeline {
        val key = Key(vertex, fragment, formats, blend, isCopied)
        // сорвавшуюся не помним: со второго раза может и собраться
        pipelines[key]?.takeUnless { it.isBroken }?.let { return it }
        val pipeline = MetalPipeline()
        pipelines[key] = pipeline
        val first = function(vertex)
        val second = function(fragment)
        dispatch_async(queues[turn++ % queues.size]) {
            autoreleasepool {
                pipeline.put(runCatching { build(first.value, second.value, vertex.attributes, formats, blend, isCopied) })
            }
        }
        return pipeline
    }

    private fun function(stage: MetalStage) = functions.getOrPut(stage) {
        val library = libraries.getOrPut(stage.text) { lazy { compile(stage) } }
        lazy { checkNotNull(library.value.newFunctionWithName(stage.entry)) { "нет функции ${stage.entry}" } }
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
        formats: List<MTLPixelFormat>,
        blend: ArtBlend,
        isCopied: Boolean,
    ): MTLRenderPipelineStateProtocol = memScoped {
        val descriptor = MTLRenderPipelineDescriptor()
        descriptor.label = fragment.name
        descriptor.vertexFunction = vertex
        descriptor.fragmentFunction = fragment
        for ((i, format) in formats.withIndex()) descriptor.colorAttachments.objectAtIndexedSubscript(i.convert()).run {
            pixelFormat = format
            mix(blend)
        }
        if (attributes.isNotEmpty()) descriptor.vertexDescriptor = layout(attributes, isCopied)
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
            else -> {
                sourceRGBBlendFactor = MTLBlendFactorOne
                sourceAlphaBlendFactor = MTLBlendFactorOne
                destinationRGBBlendFactor = MTLBlendFactorOne
                destinationAlphaBlendFactor = MTLBlendFactorOne
            }
        }
    }

    private fun layout(attributes: List<MetalAttribute>, isCopied: Boolean): MTLVertexDescriptor {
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
            stride = place.convert()
            stepFunction = if (isCopied) MTLVertexStepFunctionPerInstance else MTLVertexStepFunctionPerVertex
        }
        return descriptor
    }
}
