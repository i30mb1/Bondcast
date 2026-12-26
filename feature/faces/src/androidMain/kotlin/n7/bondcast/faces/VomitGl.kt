package n7.bondcast.faces

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/** Программа собирается в два приёма: [submit] отдаёт тексты драйверу, [finish] забирает готовое — если тот умеет собирать в стороне. */
/** @param aside где собирать; null — на месте */
internal class GlProgram(val spec: ProgramSpec, private val aside: () -> GlAside? = { null }) : ArtProgram {

    private var id = 0

    /** Отдана в другой поток; [isBuilt] — он закончил. Меняют под замком: отпустить могут раньше. */
    private var isAway = false
    @Volatile
    private var isBuilt = false
    private var isDropped = false

    var isFinished = false
        private set
    private val parts = IntArray(2)
    private val places = HashMap<String, Int>()

    /** Своё место у каждой картинки программы. */
    private val units = HashMap<String, Int>()

    override fun submit() {
        val aside = aside() ?: return build()
        isAway = true
        aside.run {
            if (!synchronized(this) { isDropped }) build()
            // другой поток увидит программу, только когда здесь всё закончено
            if (id != 0) read(GLES30.GL_LINK_STATUS)
            GLES30.glFinish()
            synchronized(this) {
                isBuilt = true
                if (isDropped) delete()
            }
        }
    }

    private fun build() {
        id = GLES30.glCreateProgram()
        for (i in parts.indices) {
            val part = GLES30.glCreateShader(if (i == 0) GLES30.GL_VERTEX_SHADER else GLES30.GL_FRAGMENT_SHADER)
            parts[i] = part
            GLES30.glShaderSource(part, spec.header + if (i == 0) spec.vertex else spec.fragment)
            GLES30.glCompileShader(part)
            GLES30.glAttachShader(id, part)
        }
        GLES30.glLinkProgram(id)
    }

    /** На месте — только с GL_KHR_parallel_shader_compile. */
    override val isReady: Boolean get() = if (isAway) isBuilt else read(COMPLETION_STATUS) != 0

    override fun finish() {
        if (read(GLES30.GL_LINK_STATUS) == 0) {
            val log = parts.joinToString("\n") { GLES30.glGetShaderInfoLog(it).orEmpty() } + GLES30.glGetProgramInfoLog(id)
            throw IllegalStateException("шейдер ${spec.name} не собрался: $log")
        }
        dropParts()
        val size = IntArray(1)
        val type = IntArray(1)
        for (i in 0 until read(GLES30.GL_ACTIVE_UNIFORMS)) {
            // у массивов часть драйверов пишет имя с [0], часть без
            val full = GLES30.glGetActiveUniform(id, i, size, 0, type, 0)
            val name = full.removeSuffix("[0]")
            places[name] = GLES30.glGetUniformLocation(id, full)
            if (type[0] == GLES30.GL_SAMPLER_2D) units[name] = units.size
        }
        isFinished = true
    }

    fun use() = GLES30.glUseProgram(id)

    /** Драйвер выкидывает ненужное ему; −1 он молча пропускает. */
    private fun place(uniform: String): Int = places[uniform] ?: -1

    override fun set(name: String, value: Int) = GLES30.glUniform1i(place(name), value)
    override fun set(name: String, value: Float) = GLES30.glUniform1f(place(name), value)
    override fun set(name: String, x: Float, y: Float) = GLES30.glUniform2f(place(name), x, y)
    override fun set(name: String, x: Float, y: Float, z: Float) = GLES30.glUniform3f(place(name), x, y, z)
    override fun set(name: String, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(place(name), x, y, z, w)
    override fun set(name: String, values: IntArray) = GLES30.glUniform1iv(place(name), values.size, values, 0)
    override fun set2(name: String, values: FloatArray) = GLES30.glUniform2fv(place(name), values.size / 2, values, 0)
    override fun set3(name: String, values: FloatArray) = GLES30.glUniform3fv(place(name), values.size / 3, values, 0)
    override fun set4(name: String, values: FloatArray) = GLES30.glUniform4fv(place(name), values.size / 4, values, 0)

    override fun set(name: String, texture: ArtTexture) {
        val unit = units[name] ?: return
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (texture as GlTexture).id)
        GLES30.glUniform1i(place(name), unit)
    }

    fun release() {
        val isBusy = synchronized(this) {
            isDropped = true
            isAway && !isBuilt
        }
        // удалит тот поток, когда доделает
        if (!isBusy) delete()
    }

    private fun delete() {
        dropParts()
        if (id != 0) GLES30.glDeleteProgram(id)
        id = 0
        places.clear()
        units.clear()
    }

    private fun dropParts() {
        for (i in parts.indices) {
            if (parts[i] != 0) GLES30.glDeleteShader(parts[i])
            parts[i] = 0
        }
    }

    private fun read(what: Int): Int = IntArray(1).also { GLES30.glGetProgramiv(id, what, it, 0) }[0]

    private companion object {
        const val COMPLETION_STATUS = 0x91B1
    }
}

internal class GlTexture(val id: Int) : ArtTexture {
    fun release() = GLES30.glDeleteTextures(1, intArrayOf(id), 0)
}

/** Кадр эфира. */
internal class GlOutput(val frame: Int, override val width: Int, override val height: Int) : ArtSurface {
    fun open() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        GLES30.glViewport(0, 0, width, height)
    }
}

/** Картинка, в которую рисуем; [formats] — по одной текстуре на выход шейдера. */
internal class GlTarget(
    override val width: Int,
    override val height: Int,
    vararg formats: ArtFormat,
    private val isMipmapped: Boolean = false,
    val hasDepth: Boolean = false,
    isRepeated: Boolean = false,
    private val isSmooth: Boolean = false,
) : ArtTarget {

    private val frame = newName(GLES30::glGenFramebuffers)
    private val textures: List<GlTexture>
    private val depth = if (hasDepth) newName(GLES30::glGenRenderbuffers) else 0

    /** Сюда рисует сглаженная: по четыре пробы на точку. У остальных — сразу в [frame]. */
    private val drawn = if (isSmooth) newName(GLES30::glGenFramebuffers) else frame
    private val samples = if (isSmooth) IntArray(formats.size) { newName(GLES30::glGenRenderbuffers) } else IntArray(0)

    override val texture: GlTexture get() = textures[0]
    override val second: GlTexture get() = textures[1]

    init {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        val levels = if (isMipmapped) 32 - Integer.numberOfLeadingZeros(maxOf(width, height)) else 1
        val wrap = if (isRepeated) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        textures = formats.mapIndexed { i, format ->
            val texture = newTexture(width, height, if (format == ArtFormat.HALF) GLES30.GL_RGBA16F else GLES30.GL_RGBA8, levels, wrap)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, COLORS[i], GLES30.GL_TEXTURE_2D, texture, 0)
            GlTexture(texture)
        }
        GLES30.glDrawBuffers(formats.size, COLORS, 0)
        if (isSmooth) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, drawn)
            for (i in formats.indices) attach(samples[i], COLORS[i], if (formats[i] == ArtFormat.HALF) GLES30.GL_RGBA16F else GLES30.GL_RGBA8)
            GLES30.glDrawBuffers(formats.size, COLORS, 0)
        }
        if (hasDepth) attach(depth, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_DEPTH_COMPONENT24)
    }

    private fun attach(buffer: Int, place: Int, format: Int) {
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, buffer)
        GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, if (isSmooth) SAMPLES else 0, format, width, height)
        GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, place, GLES30.GL_RENDERBUFFER, buffer)
    }

    /** Отдельно от создания: недоделанное надо суметь удалить. */
    fun check(name: String) {
        if (isSmooth) checkOpened(name, drawn)
        checkOpened(name, frame)
        clear()
    }

    private fun checkOpened(name: String, frame: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "в текстуру $name рисовать нельзя: $status" }
    }

    /** @param isOverwritten старое всё равно закроют целиком: плиточному видеочипу незачем его читать. */
    fun open(isOverwritten: Boolean) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, drawn)
        GLES30.glViewport(0, 0, width, height)
        if (isOverwritten) GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, textures.size, COLORS, 0)
    }

    /** Открытую; в вырезе — только его. */
    fun clear(color: FloatArray = CLEAR) {
        for (i in textures.indices) GLES30.glClearBufferfv(GLES30.GL_COLOR, i, color, 0)
    }

    fun clearDepth() = GLES30.glClearBufferfv(GLES30.GL_DEPTH, 0, FARTHEST, 0)

    /** Проход кончился, картинка ещё открыта: пробы свести в точки, а глубину и пробы забыть — плиточному видеочипу незачем выносить их в память. */
    fun close() {
        if (isSmooth) {
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, frame)
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, drawn)
            // сводит только первый выход: больше у сглаженных не бывает
            GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
            GLES30.glInvalidateFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 2, SAMPLED, 0)
        } else if (hasDepth) GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, DEPTH, 0)
    }

    fun buildMipmaps() {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        for (texture in textures) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture.id)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(frame), 0)
        if (isSmooth) GLES30.glDeleteFramebuffers(1, intArrayOf(drawn), 0)
        GLES30.glDeleteRenderbuffers(samples.size, samples, 0)
        textures.forEach { it.release() }
        if (hasDepth) GLES30.glDeleteRenderbuffers(1, intArrayOf(depth), 0)
    }

    private companion object {
        val COLORS = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1)
        val DEPTH = intArrayOf(GLES30.GL_DEPTH_ATTACHMENT)
        val SAMPLED = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_DEPTH_ATTACHMENT)

        /** Столько обещает любой чип с OpenGL ES 3.0. */
        const val SAMPLES = 4
        val FARTHEST = floatArrayOf(1f)
        val CLEAR = FloatArray(4)
    }
}

internal class GlNumbers(triangles: ShortArray) : ArtNumbers {

    val count = triangles.size
    val buffer = newName(GLES30::glGenBuffers)

    init {
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, count * 2, triangles.toBuffer(), GLES30.GL_STATIC_DRAW)
    }

    fun release() = GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
}

/** [stream] в видеопамяти. @param isSteady уходит туда один раз, см. [ArtGpu.mesh]. */
internal class GlVertices(
    private val stream: VertexStream, private val isCopied: Boolean, private val numbers: GlNumbers?, private val isSteady: Boolean = false,
) : ArtVertices {

    /** Сколько в него влезет чисел. */
    val size = stream.capacity * stream.stride

    private val vertices = newName(GLES30::glGenVertexArrays)
    private val buffer = newName(GLES30::glGenBuffers)

    init {
        GLES30.glBindVertexArray(vertices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        var offset = 0
        for (i in stream.parts.indices) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, stream.parts[i], GLES30.GL_FLOAT, false, stream.stride * 4, offset * 4)
            if (isCopied) GLES30.glVertexAttribDivisor(i, 1)
            offset += stream.parts[i]
        }
        if (numbers != null) GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, numbers.buffer)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        if (isSteady) {
            upload(floatBuffer(size))
            // иначе номера вершин следующей сетки попали бы в эту
            GLES30.glBindVertexArray(0)
        }
    }

    fun draw(through: FloatBuffer) {
        if (stream.count == 0) return
        if (isSteady) GLES30.glBindVertexArray(vertices) else upload(through)
        when {
            isCopied -> GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, stream.count)
            numbers != null -> GLES30.glDrawElements(GLES30.GL_TRIANGLES, numbers.count, GLES30.GL_UNSIGNED_SHORT, 0)
            else -> GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, stream.count)
        }
    }

    /** Прежнее место бросаем, а не переписываем: иначе драйвер ждал бы, пока его дорисуют. */
    private fun upload(through: FloatBuffer) {
        val count = stream.count * stream.stride
        through.clear()
        through.put(stream.data.raw, 0, count).flip()
        GLES30.glBindVertexArray(vertices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, size * 4, null, if (isSteady) GLES30.GL_STATIC_DRAW else GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, count * 4, through)
    }

    fun release() {
        GLES30.glDeleteVertexArrays(1, intArrayOf(vertices), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
    }
}

/** Чужие ошибки не наши: забыть их, чтобы потом увидеть свои. Счёт — потерянный контекст отвечал бы ошибкой вечно. */
internal fun dropGlErrors() {
    repeat(8) { if (GLES30.glGetError() == GLES30.GL_NO_ERROR) return }
}

internal fun checkGl() {
    val error = GLES30.glGetError()
    check(error == GLES30.GL_NO_ERROR) { "GL $error" }
}

internal inline fun newName(make: (Int, IntArray, Int) -> Unit): Int = IntArray(1).also { make(1, it, 0) }[0]

internal fun newTexture(width: Int, height: Int, format: Int, levels: Int, wrap: Int): Int {
    val texture = newName(GLES30::glGenTextures)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
    GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, format, width, height)
    val small = if (levels > 1) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, small)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
    return texture
}

internal fun floatBuffer(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

internal fun ShortArray.toBuffer(): ShortBuffer =
    ByteBuffer.allocateDirect(size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().also { it.put(this).flip() }

/** Рисовать и складывать половинную точность умеет не каждый чип с OpenGL ES 3.0. */
internal fun canDrawHalfFloat(): Boolean {
    val version = IntArray(2)
    GLES30.glGetIntegerv(GLES30.GL_MAJOR_VERSION, version, 0)
    GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION, version, 1)
    return version[0] * 10 + version[1] >= 32 || hasExtension("GL_EXT_color_buffer_half_float") || hasExtension("GL_EXT_color_buffer_float")
}

internal fun hasExtension(name: String): Boolean = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty().split(' ').contains(name)
