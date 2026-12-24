package n7.bondcast.voice

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.logging.Log
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.memes.WavFile

internal sealed interface ComputerReply {
    class Sound(val samples: ByteArray) : ComputerReply

    /** Читать нечего: одни смайлики. */
    data object Silence : ComputerReply
    data class Unavailable(val why: String) : ComputerReply
}

/** Голос с компьютера стримера: docs/voice.md. Не бросает, кроме отмены. */
internal fun interface ComputerVoice {
    suspend fun say(name: String, text: String): ComputerReply
}

/** @param server null — своего сервера нет. */
internal class ComputerVoiceImpl(private val server: suspend () -> MemeServer?, private val talk: ServerTalk) : ComputerVoice {

    override suspend fun say(name: String, text: String): ComputerReply {
        val server = server() ?: return ComputerReply.Unavailable("своего сервера нет")
        val question = ServerQuestion("/v1/voice", "voice", "v1-voice", MAX_REPLY, limitMs = WAIT_MS) { nonce ->
            buildJsonObject {
                put("nonce", nonce)
                put("name", name)
                put("text", text)
            }.toString().encodeToByteArray()
        }
        return when (val reply = talk.ask(server, question)) {
            is ServerReply.Own -> soundOf(reply.bytes)
            is ServerReply.Refused -> if (reply.code == NOTHING_TO_SAY) ComputerReply.Silence else ComputerReply.Unavailable("код ${reply.code}")
            is ServerReply.Silent -> ComputerReply.Unavailable(reply.cause)
        }
    }

    private fun soundOf(bytes: ByteArray): ComputerReply = try {
        val file = WavFile.parse(bytes)
        require(file.rate == STAGE_RATE && file.channels == 1) { "другая частота" }
        ComputerReply.Sound(bytes.copyOfRange(file.offset, file.offset + file.length))
    } catch (_: IllegalArgumentException) {
        ComputerReply.Unavailable("непонятный звук")
    }

    private companion object {
        const val NOTHING_TO_SAY = 204
        const val MAX_REPLY = 8L * 1024 * 1024

        /** Фраза готова за одну-две секунды, две разом — до двух с половиной; остальное — на дорогу. */
        const val WAIT_MS = 4_500L
    }
}

internal class ComputerVoiceWithLogging(private val origin: ComputerVoice) : ComputerVoice {

    override suspend fun say(name: String, text: String): ComputerReply = origin.say(name, text).also { reply ->
        val said = when (reply) {
            is ComputerReply.Sound -> "прочёл, ${reply.samples.size / STAGE_BYTES_PER_MS} мс"
            ComputerReply.Silence -> "читать нечего"
            is ComputerReply.Unavailable -> "не читает: ${reply.why}"
        }
        Log.i(TAG, "голос с компьютера $said")
    }
}

internal const val TAG = "Voice"
