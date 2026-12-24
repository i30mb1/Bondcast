package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import n7.bondcast.logging.Log
import okio.FileSystem
import okio.Path

/** Список донатов на диске. Запись — новый файл и переименование: обрыв оставляет прежний целым. */
internal class DonationFiles(private val disk: FileSystem, private val dir: Path, private val io: CoroutineDispatcher) {

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SavedDonation.serializer())

    suspend fun load(): List<KeptDonation> = withContext(io) {
        runCatching {
            if (!disk.exists(dir / LIST)) emptyList() else json.decodeFromString(serializer, disk.read(dir / LIST) { readUtf8() }).map(::KeptDonation)
        }.onFailure {
            // сам текст ошибки цитирует файл, а в нём имена и сообщения
            Log.w(TAG, "$LIST не прочитан: ${it::class.simpleName}")
        }.getOrDefault(emptyList())
    }

    suspend fun save(donations: List<SavedDonation>): Unit = withContext(io) {
        try {
            disk.createDirectories(dir)
            val draft = dir / "$LIST.part"
            disk.write(draft) { writeUtf8(json.encodeToString(serializer, donations)) }
            disk.atomicMove(draft, dir / LIST)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$LIST не записан: ${e::class.simpleName}")
        }
    }

    private companion object {
        const val TAG = "Donations"
        const val LIST = "donations.json"
    }
}
