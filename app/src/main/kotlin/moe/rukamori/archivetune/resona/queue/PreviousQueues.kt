/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.queue

import androidx.datastore.preferences.core.booleanPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.models.PersistQueue
import timber.log.Timber
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/** Setting: keep replaced queues so that they can be brought back (on). */
val RestoreQueueKey = booleanPreferencesKey("resona_restore_queue")

/** A queue that was replaced or cleared, with everything needed to continue it. */
data class PreviousQueue(
    val savedAt: Long,
    val queue: PersistQueue,
    val shuffle: Boolean,
    /** Timeline indices in play order, only while shuffled. */
    val shuffleOrder: List<Int>?,
    /** "Clear" turned autoplay off together with this queue. */
    val autoplayTurnedOff: Boolean = false,
) : Serializable {
    val songIds: List<String> get() = queue.items.map { it.id }

    /** Name of the list, or of the song that was playing. */
    val label: String
        get() =
            queue.title?.takeIf(String::isNotBlank)
                ?: queue.items.getOrNull(queue.mediaItemIndex)?.title
                ?: queue.items.firstOrNull()?.title.orEmpty()

    companion object {
        private const val serialVersionUID = 1L
    }
}

/** Newest first; the same songs are kept only once, with the latest position. */
fun List<PreviousQueue>.remember(
    previous: PreviousQueue,
    limit: Int = PreviousQueueStore.LIMIT,
): List<PreviousQueue> {
    if (previous.queue.items.isEmpty()) return this
    val ids = previous.songIds
    return (listOf(previous) + filterNot { it.savedAt == previous.savedAt || it.songIds == ids }).take(limit)
}

/** The last replaced queues, kept on disk so that they survive an app restart. */
class PreviousQueueStore(
    directory: File,
) {
    private val file = directory.resolve("resona_previous_queues.data")
    private val mutex = Mutex()
    private var loaded = false
    private val _queues = MutableStateFlow<List<PreviousQueue>>(emptyList())
    val queues = _queues.asStateFlow()

    suspend fun load() = edit { it }

    suspend fun remember(previous: PreviousQueue) = edit { it.remember(previous) }

    suspend fun remove(savedAt: Long) = edit { list -> list.filterNot { it.savedAt == savedAt } }

    suspend fun clear() = edit { emptyList() }

    private suspend fun edit(change: (List<PreviousQueue>) -> List<PreviousQueue>) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!loaded) {
                    _queues.value = read()
                    loaded = true
                }
                val before = _queues.value
                val after = change(before)
                if (after != before) {
                    _queues.value = after
                    write(after)
                }
            }
        }

    private fun read(): List<PreviousQueue> {
        if (!file.exists()) return emptyList()
        return try {
            ObjectInputStream(file.inputStream().buffered()).use { input ->
                (input.readObject() as List<*>).filterIsInstance<PreviousQueue>()
            }
        } catch (e: Exception) {
            Timber.w(e, "Previous queues could not be read")
            emptyList()
        }
    }

    private fun write(queues: List<PreviousQueue>) {
        val temp = file.resolveSibling("${file.name}.tmp")
        try {
            if (queues.isEmpty()) {
                file.delete()
                return
            }
            ObjectOutputStream(temp.outputStream().buffered()).use { it.writeObject(ArrayList(queues)) }
            if (!temp.renameTo(file)) error("Could not replace ${file.name}")
        } catch (e: Exception) {
            temp.delete()
            Timber.w(e, "Previous queues could not be saved")
        }
    }

    companion object {
        const val LIMIT = 5
    }
}
