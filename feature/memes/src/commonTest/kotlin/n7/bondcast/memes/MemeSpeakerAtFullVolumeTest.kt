package n7.bondcast.memes

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class MemeSpeakerAtFullVolumeTest {

    private val phone = object : PhoneVolume {
        override var isSpeakers = true
        override val max = 16
        override var level = 2
    }
    private var during: suspend () -> Unit = {}
    private val heard = ArrayList<Pair<Int, Float>>()
    private val speaker = MemeSpeakerAtFullVolume(
        object : MemeSpeaker {
            override fun keepOpen(on: Boolean) = Unit
            override suspend fun play(sound: WavSound, volume: Float, clock: MemeClock) {
                heard += phone.level to volume
                during()
            }
        },
        phone,
    )

    private suspend fun play() = speaker.play(WavSound.parse(wav(10)), 0.5f, MemeClock { 0 })

    @Test
    fun `мем играет на полной а потом громкость прежняя`() = runTest {
        play()
        assertEquals(listOf(16 to 0.5f), heard.toList())
        assertEquals(2, phone.level)
    }

    @Test
    fun `громкость возвращается и после поломки и после стопа`() = runTest {
        during = { error("дорожка потеряна") }
        assertFails { play() }
        assertEquals(2, phone.level)
        during = { awaitCancellation() }
        val meme = launch { play() }
        runCurrent()
        assertEquals(16, phone.level)
        meme.cancelAndJoin()
        assertEquals(2, phone.level)
    }

    @Test
    fun `громкость наушников не трогаем`() = runTest {
        phone.isSpeakers = false
        play()
        assertEquals(2, heard.single().first)
        assertEquals(2, phone.level)
    }

    @Test
    fun `наушники надели посреди мема — динамик вернём после следующего`() = runTest {
        during = {
            phone.isSpeakers = false
            phone.level = 5
        }
        play()
        assertEquals(5, phone.level)
        // наушники сняли, динамик так и остался на полной
        phone.isSpeakers = true
        phone.level = 16
        during = {}
        play()
        assertEquals(2, phone.level)
    }

    @Test
    fun `наушники сняли и громкость выбрали заново — она и останется`() = runTest {
        during = { phone.isSpeakers = false }
        play()
        phone.isSpeakers = true
        phone.level = 7
        during = {}
        play()
        assertEquals(7, phone.level)
    }
}
