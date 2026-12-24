package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Сцена эфира, одна на приложение: динамик телефона и очередь к нему. На ней выступают и мемы, и донаты.
 *
 * @param scope с SupervisorJob и диспетчером, который выполняет по одной задаче за раз и по порядку: в нём живёт всё состояние
 * тех, кто стоит в [line].
 */
public class Stage internal constructor(
    public val scope: CoroutineScope,
    internal val speaker: MemeSpeaker,
    internal val time: NanoTime,
) {
    public val line: StageLine = StageLine(scope)

    /**
     * Что сейчас с эфиром. Звать можно из любого потока, но сообщать должен кто-то один. В приложении это [MemeController.air]:
     * он говорит и остальным, кому это важно.
     */
    public fun air(state: AirState, unseenMs: Long = 0) {
        scope.launch { line.air(state, unseenMs) }
    }

    /**
     * Играет до конца так же, как мем: из динамика и на полной громкости телефона.
     *
     * @param samples PCM s16le, моно, 48 кГц. @param volume громкость, выбранная стримером, 0..1. @throws Exception динамик не играет.
     */
    public suspend fun play(samples: ByteArray, volume: Float): Unit =
        speaker.play(WavSound.of(samples), volume.coerceIn(0f, 1f), MemeClock(time))
}
