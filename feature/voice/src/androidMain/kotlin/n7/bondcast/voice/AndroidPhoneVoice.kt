package n7.bondcast.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import n7.bondcast.memes.WavFile
import java.io.File
import java.util.Locale

/**
 * Голосовой движок, выбранный в настройках телефона. Запускаем на одну фразу и сразу отпускаем: нужен он, только когда не читает
 * компьютер, а память в эфире дорога.
 *
 * Зовут по одной фразе: файл у всех один, поэтому и после внезапного конца приложения лишних не остаётся.
 */
internal class AndroidPhoneVoice(private val context: Context, private val io: CoroutineDispatcher) : PhoneVoice {

    override suspend fun say(phrase: String): PhoneSound? = withContext(io) {
        val started = CompletableDeferred<Int>()
        val file = File(context.cacheDir, "voice.wav")
        val engine = TextToSpeech(context) { started.complete(it) }
        try {
            if (started.await() == TextToSpeech.SUCCESS && engine.write(phrase, file)) soundOf(file) else null
        } finally {
            engine.stop()
            engine.shutdown()
            file.delete()
        }
    }

    private suspend fun TextToSpeech.write(phrase: String, file: File): Boolean {
        // русского нет — остаётся язык, выбранный в телефоне
        setLanguage(Locale.forLanguageTag("ru-RU"))
        val done = CompletableDeferred<Boolean>()
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                done.complete(true)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                done.complete(false)
            }

            @Deprecated("Зовут старые движки")
            override fun onError(utteranceId: String?) {
                done.complete(false)
            }
        })
        return synthesizeToFile(phrase, Bundle(), file, "phrase") == TextToSpeech.SUCCESS && done.await()
    }

    private fun soundOf(file: File): PhoneSound {
        val wav = WavFile.parse(file.readBytes())
        val frame = 2 * wav.channels
        // у голоса каналы одинаковые, хватит первого
        val samples = ByteArray(wav.length / wav.channels) { wav.bytes[wav.offset + it / 2 * frame + it % 2] }
        return PhoneSound(samples, wav.rate)
    }
}
