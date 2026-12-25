package n7.bondcast.memes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import n7.bondcast.logging.Log
import okio.use
import kotlin.time.Duration.Companion.seconds

/** @param memes что можно играть прямо сейчас. @param faces награды с эффектом на лицах, в том числе ещё не скачанные. */
internal data class LibraryContent(
    val state: LibraryState = LibraryState.Empty,
    val memes: List<Meme> = emptyList(),
    val faces: Set<String> = emptySet(),
)

/**
 * Мемы на телефоне: docs/memes.md, «Телефон». Новый список вступает в силу, только когда все его файлы целы, до этого
 * играют прежние. Зовут из одного потока — того же, на котором работает [scope].
 *
 * @param server свой сервер по нынешним настройкам; null — его нет.
 */
internal class MemeLibrary(
    private val scope: CoroutineScope,
    private val files: MemeFiles,
    private val api: MemeApi,
    private val io: CoroutineDispatcher,
    private val server: suspend () -> MemeServer?,
    private val rewards: () -> List<RewardInfo>?,
    private val maxBytes: Long = MAX_BYTES,
) {
    private val current = MutableStateFlow(LibraryContent())
    val content: StateFlow<LibraryContent> = current.asStateFlow()

    private var job: Job? = null

    /** Две закачки писали бы в одни и те же файлы. Ждать только прежнюю мало: её саму могли отменить, пока она ждала свою. */
    private val turn = Mutex()

    /** Обновиться просили, но до конца ещё не дошло: после эфира продолжим. */
    private var isWanted = false
    private var mayUseMetered = false
    private var isHeld = false

    private val loading = scope.launch {
        val list = withContext(io) { runCatching { files.load()?.let { it to it.memes.filter(files::hasAll) } }.getOrNull() }
        val memes = list?.second.orEmpty()
        current.value = LibraryContent(ready(memes), memes, list?.first?.faces.orEmpty())
    }

    fun refresh(allowMetered: Boolean) {
        isWanted = true
        // согласие на платную сеть действует до конца этой загрузки, даже если её прервут эфир или новый список наград
        if (allowMetered) mayUseMetered = true
        if (!isHeld) restart()
    }

    /** Идёт эфир: сеть нужна ему. Недокачанное остаётся на диске, после эфира закачка пойдёт с того же места. */
    fun hold(on: Boolean) {
        if (on == isHeld) return
        isHeld = on
        if (!on) {
            if (isWanted) restart()
        } else if (job?.isActive == true) {
            Log.i(TAG, "эфир начался, закачка остановлена")
            job?.cancel()
            show(ready(current.value.memes))
        }
    }

    /** Мемы выключили: качать незачем. */
    fun cancel() {
        isWanted = false
        mayUseMetered = false
        if (job?.isActive != true) return
        job?.cancel()
        show(ready(current.value.memes))
    }

    private fun restart() {
        job?.cancel()
        job = scope.launch {
            turn.withLock {
                loading.join()
                show(LibraryState.Loading(0, 0))
                val outcome = try {
                    sync()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "библиотека: не пишется на диск", e)
                    LibraryState.Failed(LibraryFailure.NO_SPACE)
                }
                Log.i(TAG, "библиотека: $outcome")
                isWanted = false
                mayUseMetered = false
                show(outcome)
            }
        }
    }

    private suspend fun sync(): LibraryState {
        val server = server() ?: return failed(LibraryFailure.NO_SERVER)
        // файла на сервере уже нет — список сменился, пока качали: берём новый
        repeat(LISTS) {
            val list = when (val reply = askList(server)) {
                is ListReply.Known -> reply.list
                ListReply.PanelOff -> return failed(LibraryFailure.PANEL_OFF)
                ListReply.WrongPassword -> return failed(LibraryFailure.WRONG_PASSWORD)
                ListReply.OldServer -> return failed(LibraryFailure.OLD_SERVER)
                is ListReply.Silent -> return failed(LibraryFailure.NO_ANSWER)
            }
            current.value = current.value.copy(faces = list.faces)
            when (val end = download(server, list)) {
                End.Done -> {
                    apply(list)
                    return ready(list.memes)
                }
                End.Stale -> Unit
                is End.Stopped -> return end.state
            }
        }
        return failed(LibraryFailure.NO_ANSWER)
    }

    private suspend fun askList(server: MemeServer): ListReply {
        val have = current.value.memes.size
        val first = api.list(server, rewards(), have)
        // со второго раза пойдём другим адресом: первый только что подвёл
        return if (first is ListReply.Silent) api.list(server, rewards(), have) else first
    }

    private suspend fun download(server: MemeServer, list: MemeList): End {
        if (list.files.sumOf { it.size } > maxBytes) return End.Stopped(failed(LibraryFailure.TOO_BIG))
        val missing = withContext(io) { list.files.filterNot(files::has) }
        if (missing.isEmpty()) return End.Done
        val left = withContext(io) { left(missing) }
        if (left + RESERVE > withContext(io) { files.free() }) return End.Stopped(failed(LibraryFailure.NO_SPACE))
        if (!mayDownload(server)) return End.Stopped(LibraryState.NeedsConsent(left))
        missing.forEachIndexed { index, file ->
            val absent = missing.drop(index)
            show(LibraryState.Loading(list.memes.count { meme -> meme.files.none(absent::contains) }, list.memes.size))
            val end = fetch(server, file, absent)
            if (end != End.Done) return end
        }
        return End.Done
    }

    private suspend fun fetch(server: MemeServer, file: MemeFile, absent: List<MemeFile>): End {
        var silent = 0
        var broken = 0
        while (true) {
            val offset = withContext(io) { files.partSize(file) }
            if (offset == file.size) {
                if (withContext(io) { files.finish(file) }) return End.Done
                if (++broken == TRIES_BROKEN) return End.Stopped(failed(LibraryFailure.BROKEN_FILE))
                continue
            }
            if (offset > file.size) {
                withContext(io) { files.dropPart(file) }
                continue
            }
            // сеть могла смениться: дома начали, на улице без спроса не продолжаем
            if (!mayDownload(server)) return End.Stopped(LibraryState.NeedsConsent(withContext(io) { left(absent) }))
            when (request(server, file, offset)) {
                FileReply.GONE -> return End.Stale
                FileReply.WRONG_PASSWORD -> return End.Stopped(failed(LibraryFailure.WRONG_PASSWORD))
                FileReply.PAST_END, FileReply.TOO_LONG -> {
                    withContext(io) { files.dropPart(file) }
                    if (++broken == TRIES_BROKEN) return End.Stopped(failed(LibraryFailure.BROKEN_FILE))
                }
                FileReply.DONE, FileReply.BUSY, FileReply.SILENT -> {
                    val now = withContext(io) { files.partSize(file) }
                    if (now == file.size) continue
                    // хоть что-то пришло — сеть жива, счёт неудач заново
                    if (now > offset) silent = 0
                    if (++silent == TRIES_SILENT) return End.Stopped(failed(LibraryFailure.NO_ANSWER))
                    delay(silent.seconds)
                }
            }
        }
    }

    private suspend fun request(server: MemeServer, file: MemeFile, offset: Long): FileReply = withContext(io) {
        files.append(file).use { out ->
            api.file(server, file, offset) { bytes, count ->
                try {
                    out.write(bytes, 0, count)
                } catch (e: Exception) {
                    throw StorageException(e)
                }
            }
        }
    }

    private suspend fun apply(list: MemeList) {
        withContext(io) { files.save(list) }
        current.value = current.value.copy(memes = list.memes)
        withContext(io) { files.clean(list) }
    }

    private suspend fun mayDownload(server: MemeServer): Boolean = mayUseMetered || api.isFree(server)

    private fun left(missing: List<MemeFile>): Long = missing.sumOf { (it.size - files.partSize(it)).coerceAtLeast(0) }

    private fun show(state: LibraryState) {
        current.value = current.value.copy(state = state)
    }

    private fun ready(memes: List<Meme>): LibraryState = if (memes.isEmpty()) LibraryState.Empty else LibraryState.Ready(memes.size)

    private fun failed(reason: LibraryFailure) = LibraryState.Failed(reason)

    private sealed interface End {
        data object Done : End

        /** Файла на сервере больше нет. */
        data object Stale : End
        data class Stopped(val state: LibraryState) : End
    }

    private companion object {
        const val TAG = "Memes"
        const val MAX_BYTES = 500L * 1024 * 1024

        /** Столько места телефону оставляем. */
        const val RESERVE = 100L * 1024 * 1024
        const val LISTS = 3
        const val TRIES_BROKEN = 2
        const val TRIES_SILENT = 5
    }
}
