package moe.rukamori.archivetune.resona.resume

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy

/** Plays the callbacks of the real player against a player that only knows item, position and duration. */
class ResumeLongTracksTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val minute = 60_000L

    private class FakePlayer {
        var item: MediaItem? = null
        var position = 0L
        var duration = 0L
        var playWhenReady = true
        val player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
                when (method.name) {
                    "getCurrentMediaItem" -> item
                    "getCurrentPosition" -> position
                    "getDuration" -> duration
                    "getPlayWhenReady" -> playWhenReady
                    "seekTo" -> { position = args[0] as Long }
                    else -> error(method.name)
                }
            } as Player
    }

    private val fake = FakePlayer()

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    private fun info(item: MediaItem?, position: Long) = Player.PositionInfo(null, 0, item, null, 0, position, position, -1, -1)

    private fun run(
        settings: ResumeSettings = ResumeSettings(enabled = true, remember = true),
        mayResume: Boolean = true,
        block: suspend (ResumeLongTracks) -> Unit,
    ) = runBlocking {
        val job = Job()
        val resume = ResumeLongTracks(fake.player, CoroutineScope(coroutineContext + job), folder.root, flowOf(settings)) { mayResume }
        delay(50)
        block(resume)
        delay(100)
        job.cancel()
    }

    private suspend fun ResumeLongTracks.start(id: String, durationMs: Long, position: Long = 0L, reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
        val old = fake.item
        val oldPosition = fake.position
        fake.item = item(id)
        fake.position = position
        fake.duration = durationMs
        if (old != null) onPositionDiscontinuity(info(old, oldPosition), info(fake.item, position), Player.DISCONTINUITY_REASON_REMOVE)
        onMediaItemTransition(fake.item, reason)
        delay(50)
    }

    private fun ResumeLongTracks.listenTo(position: Long) {
        onIsPlayingChanged(true)
        fake.position = position
        onIsPlayingChanged(false)
    }

    private val stored get() = ResumePointFile(folder.root).read().mapValues { it.value.positionMs }

    @Test
    fun `goes on after another song, also after a restart of the app`() {
        run { resume ->
            resume.start("mix", 120 * minute)
            resume.onIsPlayingChanged(true)
            fake.position = 42 * minute
            resume.start("song", 3 * minute)
            assertEquals(0L, fake.position)
            resume.start("mix", 120 * minute)
            assertEquals(42 * minute - 5_000, fake.position)
            assertEquals("mix", resume.notice.value?.mediaId)
        }
        fake.item = null
        run { resume ->
            resume.start("mix", 120 * minute)
            assertEquals(42 * minute - 5_000, fake.position)
        }
    }

    @Test
    fun `the same mix started anew goes on too`() = run { resume ->
        resume.start("mix", 120 * minute)
        resume.listenTo(42 * minute)
        resume.start("mix", 120 * minute)
        assertEquals(42 * minute - 5_000, fake.position)
    }

    @Test
    fun `from the start forgets the place`() {
        run { resume ->
            resume.start("mix", 120 * minute)
            resume.listenTo(42 * minute)
            resume.start("mix", 120 * minute)
            resume.startFromBeginning()
            assertEquals(0L, fake.position)
            assertNull(resume.notice.value)
        }
        assertEquals(emptyMap<String, Long>(), stored)
    }

    @Test
    fun `seeking back to the start forgets the place`() {
        run { resume ->
            resume.start("mix", 120 * minute)
            resume.listenTo(42 * minute)
            resume.onPositionDiscontinuity(info(fake.item, 42 * minute), info(fake.item, 0L), Player.DISCONTINUITY_REASON_SEEK)
        }
        assertEquals(emptyMap<String, Long>(), stored)
    }

    @Test
    fun `leaves restored queues, paused starts and repeats alone`() = run { resume ->
        resume.start("mix", 120 * minute)
        resume.listenTo(42 * minute)
        resume.start("mix", 120 * minute, position = 10 * minute)
        assertEquals(10 * minute, fake.position)
        fake.position = 42 * minute
        resume.note()
        fake.playWhenReady = false
        resume.start("mix", 120 * minute)
        assertEquals(0L, fake.position)
        fake.playWhenReady = true
        resume.start("mix", 120 * minute, reason = Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        assertEquals(0L, fake.position)
    }

    @Test
    fun `switched off, paused history and guests`() {
        run(ResumeSettings(enabled = true, remember = false)) {
            it.start("mix", 120 * minute)
            it.listenTo(42 * minute)
        }
        run(ResumeSettings(enabled = false, remember = true)) {
            it.start("mix", 120 * minute)
            it.listenTo(42 * minute)
        }
        assertEquals(emptyMap<String, Long>(), stored)
        ResumePointFile(folder.root).write(mapOf("mix" to ResumePoint(42 * minute, 1L)))
        fake.item = null
        run(mayResume = false) {
            it.start("mix", 120 * minute)
            assertEquals(0L, fake.position)
        }
    }
}
