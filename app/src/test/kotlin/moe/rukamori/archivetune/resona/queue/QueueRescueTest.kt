package moe.rukamori.archivetune.resona.queue

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.extensions.toContinuationQueue
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.PersistQueue
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.resona.queue.SongReplacements.Candidate
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.SourceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class QueueRescueTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun song(id: String, title: String = "Song $id") =
        MediaMetadata(id = id, title = title, artists = listOf(MediaMetadata.Artist(null, "Artist")), duration = 200)

    private fun previous(savedAt: Long, vararg ids: String, title: String? = null, index: Int = 0) =
        PreviousQueue(savedAt, PersistQueue(title, ids.map { song(it) }, index, 42_000L), shuffle = false, shuffleOrder = null)

    @Test
    fun newestQueueComesFirstAndOldestDropsOut() {
        val list = (1L..7L).fold(emptyList<PreviousQueue>()) { acc, i -> acc.remember(previous(i, "a$i")) }
        assertEquals(listOf(7L, 6L, 5L, 4L, 3L), list.map { it.savedAt })
    }

    @Test
    fun jumpingAroundInOnePlaylistDoesNotPushOutOtherQueues() {
        var list = emptyList<PreviousQueue>().remember(previous(1, "x", "y"))
        (2L..9L).forEach { list = list.remember(previous(it, "a", "b", "c", index = (it % 3).toInt())) }
        assertEquals(listOf(9L, 1L), list.map { it.savedAt })
    }

    @Test
    fun emptyQueueIsNotKept() {
        assertTrue(emptyList<PreviousQueue>().remember(previous(1)).isEmpty())
    }

    @Test
    fun labelIsTheListNameOrThePlayingSong() {
        assertEquals("Travel", previous(1, "a", "b", title = "Travel").label)
        assertEquals("Song b", previous(1, "a", "b", index = 1).label)
    }

    @Test
    fun queuesSurviveARestart() = runBlocking {
        val first = PreviousQueueStore(folder.root)
        val kept = PreviousQueue(5, PersistQueue("Travel", listOf(song("a"), song("b")), 1, 9_000L), true, listOf(1, 0))
        first.remember(kept)
        val second = PreviousQueueStore(folder.root)
        second.load()
        val read = second.queues.value.single()
        assertEquals(kept.songIds, read.songIds)
        assertEquals("Travel", read.label)
        assertEquals(1 to 9_000L, read.queue.mediaItemIndex to read.queue.position)
        assertEquals(listOf(1, 0), read.shuffleOrder)
        // The type is a Java-serialized object, so it must be recognised by its class.
        assertTrue(read.queue.toContinuationQueue() is ListQueue)
        second.remove(5)
        val third = PreviousQueueStore(folder.root)
        third.load()
        assertTrue(third.queues.value.isEmpty())
    }

    @Test
    fun damagedFileIsIgnored() = runBlocking {
        folder.root.resolve("resona_previous_queues.data").writeText("nonsense")
        val store = PreviousQueueStore(folder.root)
        store.remember(previous(1, "a"))
        assertEquals(1, store.queues.value.size)
    }

    @Test
    fun replacementIsRemembered() = runBlocking {
        GoneSongs(folder.root).saveReplacement("dead", song("alive"))
        val again = GoneSongs(folder.root)
        assertEquals("alive", again.replacementFor("dead")?.id)
        assertNull(again.replacementFor("other"))
    }

    @Test
    fun aSongIsReportedOnce() {
        val gone = GoneSongs(folder.root)
        gone.report(GoneSong(song("a"), "1"))
        gone.report(GoneSong(song("b"), "2"))
        gone.report(GoneSong(song("a"), "3"))
        assertEquals(listOf("a", "b"), gone.open.value.map { it.song.id })
        gone.close("a")
        assertEquals(listOf("b"), gone.open.value.map { it.song.id })
    }

    @Test
    fun onlyNotFoundCountsAsGone() {
        assertEquals(SongAvailability.GONE, SongAvailabilityChecker.fromStatus(404))
        assertEquals(SongAvailability.PRIVATE, SongAvailabilityChecker.fromStatus(403))
        assertEquals(SongAvailability.AVAILABLE, SongAvailabilityChecker.fromStatus(200))
        assertEquals(SongAvailability.AVAILABLE, SongAvailabilityChecker.fromStatus(401))
        listOf(400, 429, 500, 503).forEach { assertEquals(SongAvailability.UNKNOWN, SongAvailabilityChecker.fromStatus(it)) }
    }

    @Test
    fun otherSourcesSayThemselvesWhatIsGone() {
        assertTrue(SongAvailabilityChecker.isGoneAtSource(IOException("x", SourceException(FailureReason.NOT_FOUND, "gone"))))
        assertFalse(SongAvailabilityChecker.isGoneAtSource(IOException("x", SourceException(FailureReason.RATE_LIMITED, "wait"))))
        assertFalse(SongAvailabilityChecker.isGoneAtSource(IOException("x")))
    }

    private val wanted = Candidate("dead", "Nice Song", listOf("Some Band"), 200)

    @Test
    fun sameRecordingWinsOverLiveAndRemix() {
        val best =
            SongReplacements.best(
                wanted,
                listOf(
                    Candidate("live", "Nice Song (Live)", listOf("Some Band"), 260),
                    Candidate("remix", "Nice Song (Club Remix)", listOf("Some Band"), 201),
                    Candidate("same", "Nice Song", listOf("Some Band"), 201),
                    Candidate("dead", "Nice Song", listOf("Some Band"), 200),
                ),
            )
        assertEquals("same", best.first().id)
        assertFalse(best.any { it.id == "dead" })
    }

    @Test
    fun otherSongsAndOtherArtistsAreNoReplacement() {
        val best =
            SongReplacements.best(
                wanted,
                listOf(
                    Candidate("a", "Another Track", listOf("Some Band"), 200),
                    Candidate("b", "Nice Song", listOf("Someone Else"), 200),
                ),
            )
        assertTrue(best.isEmpty())
    }

    @Test
    fun videoUploadWithArtistInTitleIsAccepted() {
        val best =
            SongReplacements.best(wanted, listOf(Candidate("v", "Some Band - Nice Song (Official Video)", listOf("Fan Channel"), 203)))
        assertEquals(listOf("v"), best.map { it.id })
    }

    @Test
    fun otherAlphabetsWork() {
        val best =
            SongReplacements.best(
                Candidate("dead", "群青", listOf("YOASOBI"), 249),
                listOf(Candidate("x", "夜に駆ける", listOf("YOASOBI"), 260), Candidate("y", "群青", listOf("YOASOBI"), 249)),
            )
        assertEquals(listOf("y"), best.map { it.id })
    }
}
