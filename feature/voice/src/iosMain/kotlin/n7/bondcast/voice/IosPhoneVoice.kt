package n7.bondcast.voice

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Buffer
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.darwin.NSObject
import kotlin.math.roundToInt

/** Голос iPhone. Звук забираем кусками в память, из динамика система при этом ничего не играет. Зовут по одной фразе. */
@OptIn(ExperimentalForeignApi::class)
internal class IosPhoneVoice : PhoneVoice {

    /** Система держит его слабо, поэтому он здесь. */
    private var listener: SpeechEnd? = null

    override suspend fun say(phrase: String): PhoneSound? = withContext(Dispatchers.Main) {
        val sound = Buffer()
        var rate = 0
        val isWhole = CompletableDeferred<Unit>()
        val spoken = SpeechEnd()
        listener = spoken
        val synthesizer = AVSpeechSynthesizer()
        synthesizer.delegate = spoken
        val utterance = AVSpeechUtterance(string = phrase)
        // русского нет — читает голос языка телефона
        AVSpeechSynthesisVoice.voiceWithLanguage("ru-RU")?.let { utterance.voice = it }
        try {
            synthesizer.writeUtterance(utterance) { piece ->
                val pcm = piece as? AVAudioPCMBuffer
                when {
                    isWhole.isCompleted -> Unit
                    // пустой кусок — конец фразы
                    pcm == null || pcm.frameLength == 0u -> isWhole.complete(Unit)
                    else -> {
                        rate = pcm.format.sampleRate.roundToInt()
                        sound.add(pcm)
                    }
                }
            }
            // пустого куска может и не быть, а последний иногда приходит уже после «договорил»
            val late = launch {
                spoken.end.await()
                delay(LAST_PIECE_MS)
                isWhole.complete(Unit)
            }
            isWhole.await()
            late.cancel()
        } finally {
            isWhole.complete(Unit)
            synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            synthesizer.delegate = null
            listener = null
        }
        if (sound.size == 0L) null else PhoneSound(sound.readByteArray(), rate)
    }

    /** Первый канал: у голоса он один. Старые голоса отдают целые числа, новые — дробные. */
    private fun Buffer.add(pcm: AVAudioPCMBuffer) {
        val count = pcm.frameLength.toInt()
        val step = pcm.stride.toInt()
        val whole = pcm.int16ChannelData?.get(0)
        val real = pcm.floatChannelData?.get(0)
        for (i in 0 until count) {
            val sample = when {
                whole != null -> whole[i * step].toInt()
                real != null -> (real[i * step].coerceIn(-1f, 1f) * 32_767).roundToInt()
                else -> return
            }
            writeShortLe(sample)
        }
    }

    private companion object {
        const val LAST_PIECE_MS = 300L
    }
}

private class SpeechEnd : NSObject(), AVSpeechSynthesizerDelegateProtocol {
    val end = CompletableDeferred<Unit>()

    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) {
        end.complete(Unit)
    }
}
