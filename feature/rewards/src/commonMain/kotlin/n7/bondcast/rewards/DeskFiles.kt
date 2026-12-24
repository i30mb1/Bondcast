package n7.bondcast.rewards

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import n7.bondcast.logging.Log
import okio.FileSystem
import okio.Path
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Команда панели, которую телефон уже брал. @param result null — взял, но до конца не довёл. */
@Serializable
internal data class SavedCommand(val id: String, val result: JsonObject? = null)

/** Журнал и выполненные команды на диске. Запись — новый файл и переименование: обрыв оставляет прежний целым. */
internal class DeskFiles(private val disk: FileSystem, private val dir: Path, private val io: CoroutineDispatcher) {

    private val json = Json { ignoreUnknownKeys = true }

    private val journalTurn = Mutex()

    /** Какая версия журнала уже на диске. */
    private var written = -1

    suspend fun loadJournal(): SavedJournal = read(ORDERS, SavedJournal.serializer()) ?: SavedJournal(newId())

    /** Всё, что в журнале сейчас, — на диске. false — записать не вышло. */
    suspend fun save(journal: OrderJournal): Boolean = journalTurn.withLock {
        val version = journal.version.value
        version == written || write(ORDERS, SavedJournal.serializer(), journal.saved()).also { if (it) written = version }
    }

    suspend fun loadCommands(): List<SavedCommand> = read(COMMANDS, ListSerializer(SavedCommand.serializer())).orEmpty()

    suspend fun save(commands: List<SavedCommand>): Boolean = write(COMMANDS, ListSerializer(SavedCommand.serializer()), commands)

    private suspend fun <T> read(name: String, serializer: KSerializer<T>): T? = withContext(io) {
        runCatching {
            if (!disk.exists(dir / name)) null else json.decodeFromString(serializer, disk.read(dir / name) { readUtf8() })
        }.onFailure { Log.w(TAG, "$name не прочитан: ${it::class.simpleName}") }.getOrNull()
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T): Boolean = withContext(io) {
        try {
            disk.createDirectories(dir)
            val draft = dir / "$name.part"
            disk.write(draft) { writeUtf8(json.encodeToString(serializer, value)) }
            disk.atomicMove(draft, dir / name)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name не записан", e)
            false
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun newId(): String = Uuid.random().toHexString()

    private companion object {
        const val TAG = "Rewards"
        const val ORDERS = "orders.json"
        const val COMMANDS = "commands.json"
    }
}
