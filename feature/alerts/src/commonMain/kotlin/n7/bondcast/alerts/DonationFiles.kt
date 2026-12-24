package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import n7.bondcast.logging.Log
import okio.FileSystem
import okio.Path

/**
 * Список донатов на диске. Запись — новый файл и переименование: обрыв оставляет прежний целым. Прочиталось не всё — прежний файл
 * откладываем рядом: следующая запись стёрла бы то, чего мы не поняли.
 */
internal class DonationFiles(private val disk: FileSystem, private val dir: Path, private val io: CoroutineDispatcher) {

    private val json = Json {
        ignoreUnknownKeys = true
        // отметку, которой в этой версии нет, считаем «не показан»
        coerceInputValues = true
    }
    private val serializer = ListSerializer(SavedDonation.serializer())

    suspend fun load(): List<KeptDonation> = withContext(io) {
        var broken = 0
        val saved = runCatching {
            if (!disk.exists(dir / LIST)) return@withContext emptyList()
            json.parseToJsonElement(disk.read(dir / LIST) { readUtf8() }).jsonArray.mapNotNull { record ->
                runCatching { json.decodeFromJsonElement(SavedDonation.serializer(), record) }.onFailure { broken++ }.getOrNull()
            }
        }.onFailure {
            // сам текст ошибки цитирует файл, а в нём имена и сообщения
            Log.w(TAG, "$LIST не прочитан: ${it::class.simpleName}")
        }
        if (broken > 0) Log.w(TAG, "$LIST: не прочитано записей: $broken")
        if (broken > 0 || saved.isFailure) setAside()
        saved.getOrDefault(emptyList()).map(::KeptDonation)
    }

    private fun setAside() {
        runCatching { disk.copy(dir / LIST, dir / BAD) }
            .recoverCatching { disk.atomicMove(dir / LIST, dir / BAD) }
            .onFailure { Log.w(TAG, "$LIST не отложен: ${it::class.simpleName}") }
    }

    /** @return false — не записан, попробовать позже. */
    suspend fun save(donations: List<SavedDonation>): Boolean = withContext(io) {
        try {
            disk.createDirectories(dir)
            val draft = dir / "$LIST.part"
            disk.write(draft) { writeUtf8(json.encodeToString(serializer, donations)) }
            disk.atomicMove(draft, dir / LIST)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$LIST не записан: ${e::class.simpleName}")
            false
        }
    }

    private companion object {
        const val TAG = "Donations"
        const val LIST = "donations.json"
        const val BAD = "donations.json.bad"
    }
}
