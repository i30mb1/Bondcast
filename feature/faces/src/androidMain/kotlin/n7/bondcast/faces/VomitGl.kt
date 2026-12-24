package n7.bondcast.faces

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/** Программа собирается в два приёма: [submit] отдаёт тексты драйверу, [finish] забирает готовое — если тот умеет собирать в стороне. */
internal class GlProgram(private val name: String, private val vertex: String, private val fragment: String) {

    private var id = 0
    private val parts = IntArray(2)
    private val places = HashMap<String, Int>()

    fun submit(header: String) {
        id = GLES30.glCreateProgram()
        for (i in parts.indices) {
            val part = GLES30.glCreateShader(if (i == 0) GLES30.GL_VERTEX_SHADER else GLES30.GL_FRAGMENT_SHADER)
            parts[i] = part
            GLES30.glShaderSource(part, header + if (i == 0) vertex else fragment)
            GLES30.glCompileShader(part)
            GLES30.glAttachShader(id, part)
        }
        GLES30.glLinkProgram(id)
    }

    /** Звать только с GL_KHR_parallel_shader_compile. */
    fun isCompiled(): Boolean = read(COMPLETION_STATUS) != 0

    fun finish() {
        if (read(GLES30.GL_LINK_STATUS) == 0) {
            val log = parts.joinToString("\n") { GLES30.glGetShaderInfoLog(it).orEmpty() } + GLES30.glGetProgramInfoLog(id)
            throw IllegalStateException("шейдер $name не собрался: $log")
        }
        dropParts()
        val size = IntArray(1)
        val type = IntArray(1)
        for (i in 0 until read(GLES30.GL_ACTIVE_UNIFORMS)) {
            // у массивов часть драйверов пишет имя с [0], часть без
            val full = GLES30.glGetActiveUniform(id, i, size, 0, type, 0)
            places[full.removeSuffix("[0]")] = GLES30.glGetUniformLocation(id, full)
        }
    }

    fun use() = GLES30.glUseProgram(id)

    /** Драйвер выкидывает ненужное ему; −1 он молча пропускает. */
    operator fun get(uniform: String): Int = places[uniform] ?: -1

    fun release() {
        dropParts()
        if (id != 0) GLES30.glDeleteProgram(id)
        id = 0
        places.clear()
    }

    private fun dropParts() {
        for (i in parts.indices) {
            if (parts[i] != 0) GLES30.glDeleteShader(parts[i])
            parts[i] = 0
        }
    }

    private fun read(what: Int): Int = ONE.also { GLES30.glGetProgramiv(id, what, it, 0) }[0]

    private companion object {
        const val COMPLETION_STATUS = 0x91B1
        val ONE = IntArray(1)
    }
}

/** Картинка, в которую рисуем; [formats] — по одной текстуре на выход шейдера. */
internal class GlTarget(val width: Int, val height: Int, vararg formats: Int, isMipmapped: Boolean = false) {

    private val frame = newName(GLES30::glGenFramebuffers)
    private val textures = IntArray(formats.size)

    val texture: Int get() = textures[0]
    val second: Int get() = textures[1]

    init {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        val levels = if (isMipmapped) 32 - Integer.numberOfLeadingZeros(maxOf(width, height)) else 1
        for (i in formats.indices) {
            textures[i] = newTexture(width, height, formats[i], levels, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, COLORS[i], GLES30.GL_TEXTURE_2D, textures[i], 0)
        }
        GLES30.glDrawBuffers(formats.size, COLORS, 0)
    }

    /** Отдельно от создания: недоделанное надо суметь удалить. */
    fun check(name: String) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "в текстуру $name рисовать нельзя: $status" }
        clear()
    }

    /** @param isOverwritten старое всё равно закроют целиком: плиточному видеочипу незачем его читать. */
    fun open(isOverwritten: Boolean) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        GLES30.glViewport(0, 0, width, height)
        if (isOverwritten) GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, textures.size, COLORS, 0)
    }

    /** Открытую; в вырезе — только его. */
    fun clear(color: FloatArray = CLEAR) {
        for (i in textures.indices) GLES30.glClearBufferfv(GLES30.GL_COLOR, i, color, 0)
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(frame), 0)
        GLES30.glDeleteTextures(textures.size, textures, 0)
    }

    private companion object {
        val COLORS = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1)
        val CLEAR = FloatArray(4)
    }
}

/** [stream] в видеопамяти. @param indices буфер номеров вершин или 0. */
internal class GlVertices(private val stream: VertexStream, isInstanced: Boolean, indices: Int = 0) {

    private val vertices = newName(GLES30::glGenVertexArrays)
    private val buffer = newName(GLES30::glGenBuffers)
    private val bytes = stream.capacity * stream.stride * 4

    init {
        GLES30.glBindVertexArray(vertices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, bytes, null, GLES30.GL_DYNAMIC_DRAW)
        var offset = 0
        for (i in stream.parts.indices) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, stream.parts[i], GLES30.GL_FLOAT, false, stream.stride * 4, offset * 4)
            if (isInstanced) GLES30.glVertexAttribDivisor(i, 1)
            offset += stream.parts[i]
        }
        if (indices != 0) GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices)
        GLES30.glBindVertexArray(0)
    }

    /** Прежнее место бросаем, а не переписываем: иначе драйвер ждал бы, пока его дорисуют. @param through куда влезет любой поток. */
    fun upload(through: FloatBuffer) {
        val count = stream.count * stream.stride
        through.clear()
        through.put(stream.data.raw, 0, count).flip()
        GLES30.glBindVertexArray(vertices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, bytes, null, GLES30.GL_DYNAMIC_DRAW)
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
