package n7.bondcast.faces

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Metal.MTLBindingProtocol
import platform.Metal.MTLBindingTypeBuffer
import platform.Metal.MTLBindingTypeSampler
import platform.Metal.MTLBindingTypeTexture
import platform.Metal.MTLBufferBindingProtocol
import platform.Metal.MTLClearColorMake
import platform.Metal.MTLCommandBufferStatusCompleted
import platform.Metal.MTLCompileOptions
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLFunctionProtocol
import platform.Metal.MTLLanguageVersion2_3
import platform.Metal.MTLLoadActionClear
import platform.Metal.MTLOriginMake
import platform.Metal.MTLPipelineOptionBindingInfo
import platform.Metal.MTLPipelineOptionBufferTypeInfo
import platform.Metal.MTLPixelFormatRGBA16Float
import platform.Metal.MTLPixelFormatRGBA8Unorm
import platform.Metal.MTLPrimitiveTypeTriangle
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLRenderPipelineDescriptor
import platform.Metal.MTLRenderPipelineReflection
import platform.Metal.MTLRenderPipelineStateProtocol
import platform.Metal.MTLResourceStorageModeShared
import platform.Metal.MTLSamplerDescriptor
import platform.Metal.MTLSizeMake
import platform.Metal.MTLStoreActionStore
import platform.Metal.MTLStructMember
import platform.Metal.MTLTextureDescriptor
import platform.Metal.MTLTextureUsageRenderTarget
import platform.Metal.MTLTextureUsageShaderRead
import platform.Metal.MTLVertexDescriptor
import platform.Metal.MTLVertexFormatFloat2
import platform.Metal.MTLVertexFormatFloat3
import platform.Metal.MTLVertexFormatFloat4
import platform.Metal.MTLVertexStepFunctionPerInstance
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Перевод шейдеров на Metal: не отстал ли от GLSL, собирается ли и туда ли указывают таблицы. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class MetalShadersTest {

    private val specs = listOf(false, true).flatMap { allPrograms(it).values.flatten() }

    @Test
    fun `перевод сделан из нынешних шейдеров`() {
        val stale = specs.filter { it.fingerprint() != it.metal().fingerprint }.map { "${it.kit} ${it.name}" }
        assertTrue(stale.isEmpty(), "шейдеры поменяли, а перевод старый: $stale. Запустить feature/faces/metal.py")
    }

    @Test
    fun `атрибуты вершин совпадают с потоками`() {
        for (spec in specs) {
            val attributes = spec.metal().vertex.attributes
            assertEquals(attributes.indices.toList(), attributes.map { it.index }, "${spec.kit} ${spec.name}")
            // а потоки с этим же списком сверяет AllArtsTest
            assertEquals(spec.vertices, attributes.map { it.size }, "${spec.kit} ${spec.name}")
        }
    }

    @Test
    fun `все программы собираются и таблицы указывают куда надо`() {
        val metal = device() ?: return
        val functions = HashMap<String, MTLFunctionProtocol>()
        for (spec in specs) {
            val name = "${spec.kit} ${spec.name}"
            val program = spec.metal()
            val vertex = functions.getOrPut(program.vertex.text) { metal.function(program.vertex) }
            val fragment = functions.getOrPut(program.fragment.text) { metal.function(program.fragment) }
            assertEquals(spec.into.size, program.fragment.outputs, name)
            val (_, reflection) = metal.pipeline(spec, vertex, fragment)
            check(name, program.vertex, reflection.vertexBindings)
            check(name, program.fragment, reflection.fragmentBindings)
        }
        println("Metal, ${metal.name}: собрано текстов ${functions.size}, программ ${specs.size}")
    }

    /** Без переворота в вершинах строки встали бы вверх ногами. */
    @Test
    fun `копия кадра не переворачивается`() {
        val metal = device() ?: return
        val spec = VomitPrograms(isLight = false).copy
        val program = spec.metal()
        val (pipeline) = metal.pipeline(spec, metal.function(program.vertex), metal.function(program.fragment))
        val description = MTLTextureDescriptor.texture2DDescriptorWithPixelFormat(MTLPixelFormatRGBA8Unorm, 2u, 2u, false)
        description.usage = MTLTextureUsageShaderRead or MTLTextureUsageRenderTarget
        val from = assertNotNull(metal.newTextureWithDescriptor(description))
        val to = assertNotNull(metal.newTextureWithDescriptor(description))
        val opaque = 255.toByte()
        val pixels = byteArrayOf(10, 0, 0, opaque, 20, 0, 0, opaque, 30, 0, 0, opaque, 40, 0, 0, opaque)
        val upload = pixels.usePinned { metal.newBufferWithBytes(it.addressOf(0), 16u, MTLResourceStorageModeShared) }
        val read = assertNotNull(metal.newBufferWithLength(16u, MTLResourceStorageModeShared))
        val whole = MTLSizeMake(2u, 2u, 1u)
        val corner = MTLOriginMake(0u, 0u, 0u)

        val commands = assertNotNull(assertNotNull(metal.newCommandQueue()).commandBuffer())
        assertNotNull(commands.blitCommandEncoder()).run {
            copyFromBuffer(assertNotNull(upload), 0u, 8u, 16u, whole, from, 0u, 0u, corner)
            endEncoding()
        }
        val pass = MTLRenderPassDescriptor()
        pass.colorAttachments.objectAtIndexedSubscript(0u).run {
            texture = to
            loadAction = MTLLoadActionClear
            clearColor = MTLClearColorMake(0.0, 0.0, 0.0, 0.0)
            storeAction = MTLStoreActionStore
        }
        assertNotNull(commands.renderCommandEncoderWithDescriptor(pass)).run {
            setRenderPipelineState(pipeline)
            setFragmentTexture(from, program.fragment.textures.getValue("cam").toULong())
            setFragmentSamplerState(metal.newSamplerStateWithDescriptor(MTLSamplerDescriptor()), program.fragment.samplers.getValue("cam").toULong())
            drawPrimitives(MTLPrimitiveTypeTriangle, 0u, 3u)
            endEncoding()
        }
        assertNotNull(commands.blitCommandEncoder()).run {
            copyFromTexture(to, 0u, 0u, corner, whole, read, 0u, 8u, 16u)
            endEncoding()
        }
        commands.commit()
        commands.waitUntilCompleted()
        assertEquals(MTLCommandBufferStatusCompleted, commands.status, commands.error?.localizedDescription)
        val bytes = assertNotNull(read.contents()).reinterpret<ByteVar>()
        assertContentEquals(pixels, ByteArray(16) { bytes[it] })
    }

    /** Metal есть только у загруженного симулятора, а Gradle по умолчанию запускает тесты без загрузки. */
    private fun device(): MTLDeviceProtocol? =
        MTLCreateSystemDefaultDevice().also { if (it == null) println("ПРОПУЩЕНО: у симулятора нет Metal, шейдеры не проверены") }

    private fun MTLDeviceProtocol.function(stage: MetalStage): MTLFunctionProtocol = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val options = MTLCompileOptions().apply { languageVersion = MTLLanguageVersion2_3 }
        val library = newLibraryWithSource(stage.text, options, error.ptr)
        assertNotNull(library, "${stage.entry}: ${error.value?.localizedDescription}")
        assertNotNull(library.newFunctionWithName(stage.entry), stage.entry)
    }

    private fun MTLDeviceProtocol.pipeline(
        spec: ProgramSpec,
        vertex: MTLFunctionProtocol,
        fragment: MTLFunctionProtocol,
    ): Pair<MTLRenderPipelineStateProtocol, MTLRenderPipelineReflection> = memScoped {
        val descriptor = MTLRenderPipelineDescriptor()
        descriptor.vertexFunction = vertex
        descriptor.fragmentFunction = fragment
        for ((i, format) in spec.into.withIndex()) {
            descriptor.colorAttachments.objectAtIndexedSubscript(i.toULong()).pixelFormat =
                if (format == ArtFormat.HALF) MTLPixelFormatRGBA16Float else MTLPixelFormatRGBA8Unorm
        }
        if (spec.depth != ArtDepth.NONE) descriptor.depthAttachmentPixelFormat = MetalChip.DEPTH
        val attributes = spec.metal().vertex.attributes
        if (attributes.isNotEmpty()) descriptor.vertexDescriptor = layout(attributes)
        val error = alloc<ObjCObjectVar<NSError?>>()
        val reflection = alloc<ObjCObjectVar<MTLRenderPipelineReflection?>>()
        val details = MTLPipelineOptionBindingInfo or MTLPipelineOptionBufferTypeInfo
        val state = newRenderPipelineStateWithDescriptor(descriptor, details, reflection.ptr, error.ptr)
        assertNotNull(state, "${spec.kit} ${spec.name}: ${error.value?.localizedDescription}") to assertNotNull(reflection.value)
    }

    private fun layout(attributes: List<MetalAttribute>): MTLVertexDescriptor {
        val descriptor = MTLVertexDescriptor()
        val buffer = MetalStage.VERTEX_BUFFER.toULong()
        var offset = 0
        for (attribute in attributes) {
            descriptor.attributes.objectAtIndexedSubscript(attribute.index.toULong()).run {
                format = when (attribute.size) {
                    2 -> MTLVertexFormatFloat2
                    3 -> MTLVertexFormatFloat3
                    else -> MTLVertexFormatFloat4
                }
                this.offset = offset.toULong()
                bufferIndex = buffer
            }
            offset += attribute.size * 4
        }
        descriptor.layouts.objectAtIndexedSubscript(buffer).run {
            stride = offset.toULong()
            stepFunction = MTLVertexStepFunctionPerInstance
        }
        return descriptor
    }

    /** Сверяет таблицы с тем, что увидел в тексте сам Metal. */
    private fun check(name: String, stage: MetalStage, bindings: List<*>) {
        val place = "$name, ${stage.entry}"
        for (binding in bindings) {
            binding as MTLBindingProtocol
            val index = binding.index.toInt()
            when (binding.type) {
                MTLBindingTypeTexture -> assertEquals(stage.textures[binding.name], index, "$place: картинка ${binding.name}")
                MTLBindingTypeSampler -> assertEquals(stage.samplers[binding.name.removeSuffix("Smplr")], index, "$place: выборка ${binding.name}")
                // буфер вершин Metal тоже показывает, но имён чисел у него нет
                MTLBindingTypeBuffer -> if (index != MetalStage.VERTEX_BUFFER) {
                    assertEquals(MetalStage.NUMBERS_BUFFER, index, place)
                    checkNumbers(place, stage, binding as MTLBufferBindingProtocol)
                }
            }
        }
    }

    private fun checkNumbers(place: String, stage: MetalStage, binding: MTLBufferBindingProtocol) {
        val least = binding.bufferDataSize.toInt()
        assertTrue(stage.size in least until least + 16, "$place: в таблице ${stage.size} байт, Metal ждёт $least")
        val members = assertNotNull(binding.bufferStructType, place).members.map { it as MTLStructMember }
        assertEquals(stage.numbers.keys, members.map { it.name }.toSet(), place)
        for (member in members) {
            val numbers = stage.numbers.getValue(member.name)
            val array = member.arrayType()
            assertEquals(numbers.offset, member.offset.toInt(), "$place: ${member.name}")
            assertEquals(numbers.count, array?.arrayLength?.toInt() ?: 1, "$place: ${member.name}")
            assertEquals(numbers.stride, array?.stride?.toInt() ?: 0, "$place: ${member.name}")
        }
    }
}
