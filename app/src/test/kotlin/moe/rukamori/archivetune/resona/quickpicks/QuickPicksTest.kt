package moe.rukamori.archivetune.resona.quickpicks

import com.google.common.collect.ImmutableList
import moe.rukamori.archivetune.home.QuickPickSeed
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.resona.quickpicks.QuickPickTaste.Listen
import moe.rukamori.archivetune.resona.quickpicks.QuickPickTaste.Signals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QuickPicksTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1000 * day
    private val minute = 60_000L

    @Test
    fun seekingForwardIsNoLongListen() {
        // Jumped to the end of a 4-minute song after 40 s: only 40 s were heard.
        assertFalse(QuickPickTaste.isLongListen(Listen(playedMs = 40_000, durationMs = 4 * minute, atMs = now)))
        assertTrue(QuickPickTaste.isLongListen(Listen(playedMs = 3 * minute, durationMs = 4 * minute, atMs = now)))
        assertFalse(QuickPickTaste.isLongListen(Listen(playedMs = minute, durationMs = null, atMs = now)))
        assertTrue(QuickPickTaste.isLongListen(Listen(playedMs = 2 * minute, durationMs = null, atMs = now)))
    }

    @Test
    fun shortListensRejectASongUnlessItWasKept() {
        val short = listOf(Listen(20_000, 4 * minute, now))
        assertTrue(QuickPickTaste.isRejected(Signals("a", listens = short)))
        assertFalse(QuickPickTaste.isRejected(Signals("a", likedAtMs = now, listens = short)))
        assertFalse(QuickPickTaste.isRejected(Signals("a", listens = short + Listen(3 * minute, 4 * minute, now))))
        assertFalse(QuickPickTaste.isRejected(Signals("a")))
        assertEquals(0.0, QuickPickTaste.score(Signals("a", listens = short), now, isShown = true), 0.0)
    }

    @Test
    fun ranksKeptRecentAndShownSongsFirst() {
        val listened = Signals("listened", listens = listOf(Listen(3 * minute, 4 * minute, now)))
        val saved = Signals("saved", savedAtMs = now)
        val downloaded = Signals("downloaded", savedAtMs = now, downloadedAtMs = now)
        val oldLike = Signals("oldLike", likedAtMs = now - 28 * day, savedAtMs = now - 28 * day)
        val skipped = Signals("skipped", listens = listOf(Listen(10_000, 4 * minute, now)))
        val all = listOf(oldLike, skipped, listened, saved, downloaded)
        assertEquals(
            listOf("downloaded", "saved", "listened", "oldLike"),
            QuickPickTaste.rank(all, now, shownIds = emptySet()),
        )
        assertEquals(
            "saved",
            QuickPickTaste.rank(listOf(Signals("other", likedAtMs = now), saved), now, shownIds = setOf("saved")).first(),
        )
    }

    @Test
    fun seedsFollowTasteFirstAndAreUsedOnce() {
        val taste = (1..5).map { seed("t$it") }
        val history = (1..5).map { seed("h$it") }
        val shown = (1..5).map { seed("s$it") }
        val first = QuickPicksPager.pickSeeds(taste, history, shown, emptySet(), Random(1)).map { it.id }
        assertEquals(listOf("t1", "t2", "t3", "h1"), first)
        val second = QuickPicksPager.pickSeeds(taste, history, shown, first.toSet(), Random(1)).map { it.id }
        assertEquals(listOf("t4", "t5", "h2"), second.take(3))
        assertEquals(4, second.size)
        // Without taste and history the oldest unused cards lead, so the shelf does not drift away.
        assertEquals(
            listOf("s2", "s3", "s4", "s5"),
            QuickPicksPager.pickSeeds(emptyList(), emptyList(), shown, setOf("s1"), Random(1)).map { it.id },
        )
        val all = (taste + history + shown).map { it.id }.toSet()
        assertEquals(4, QuickPicksPager.pickSeeds(taste, history, shown, all, Random(1)).size)
    }

    @Test
    fun newSongsTakeTurnsAndNeverRepeat() {
        val a = listOf(song("1"), song("2"), song("3"))
        val b = listOf(song("4"), song("2"), song("5"), song("6", title = "Title 1"), song("7"))
        val picked =
            QuickPicksPager.pickNewSongs(
                related = listOf(a, b),
                excludedIds = setOf("5"),
                known = listOf(seed("9", title = "Title 3")),
                limit = 10,
            )
        assertEquals(listOf("1", "4", "2", "7"), picked.map { it.id })
        assertEquals(2, QuickPicksPager.pickNewSongs(listOf(a, b), emptySet(), emptyList(), limit = 2).size)
    }

    @Test
    fun versionsOfOneSongShareAKey() {
        val homewrecker = QuickPicksPager.nameKey("Homewrecker", "sombr")
        assertEquals(homewrecker, QuickPicksPager.nameKey("sombr - homewrecker | Lyrics", "Some Channel"))
        val badDreams = QuickPicksPager.nameKey("Bad Dreams", "Teddy Swims")
        assertEquals(badDreams, QuickPicksPager.nameKey("Bad Dreams (HUGEL Remix)", "Teddy Swims"))
        assertEquals(badDreams, QuickPicksPager.nameKey("Bad Dreams - HUGEL Remix", "Teddy Swims"))
        assertEquals(
            QuickPicksPager.nameKey("Dracula", "Tame Impala"),
            QuickPicksPager.nameKey("Dracula (feat. JENNIE)", "Tame Impala"),
        )
        assertFalse(QuickPicksPager.nameKey("Animal", "KATSEYE") == QuickPicksPager.nameKey("Animal", "Neon Trees"))
        assertTrue(QuickPicksPager.nameKey("(Untitled)", "A").startsWith("(untitled)"))
    }

    @Test
    fun lessLikeThisBlocksTheSongAndMakesSimilarOnesRare() {
        val dislike = QuickPickDislike("d", QuickPicksPager.nameKey("Title d", "Artist"), "artist", now, listOf("r1", "r2"))
        val rules = QuickPickDislikeRules(listOf(dislike), now)
        assertTrue(rules.isBlocked(seed("d", "Title d")))
        assertTrue(rules.isBlocked(seed("other", "Title d (Remix)")))
        assertTrue(rules.isRare(seed("x", "Title x")))
        assertTrue(rules.isRare(seed("r1")))
        assertTrue(rules.isUsableSeed(seed("y")))

        val related = listOf(listOf(song("d"), song("a"), song("b"), song("r1", artist = "Else"), song("c", artist = "Else")))
        val picked = QuickPicksPager.pickNewSongs(related, emptySet(), emptyList(), limit = 10, rules = rules)
        assertEquals(listOf("a", "c"), picked.map { it.id })

        val later = QuickPickDislikeRules(listOf(dislike), now + QuickPickDislikeRules.ACTIVE_MS)
        assertTrue(later.isBlocked(seed("d", "Title d")))
        assertFalse(later.isRare(seed("x", "Title x")))

        val thrice = QuickPickDislikeRules((1..3).map { dislike.copy(songId = "d$it", nameKey = "n$it") }, now)
        assertTrue(thrice.isBlocked(seed("x", "Title x")))
    }

    @Test
    fun lessLikeThisNeverEmptiesQuickPicks() {
        // New app: the only played song and everything related to it is similar to the disliked one.
        val dislike = QuickPickDislike("d", "n", "disliked", now, listOf("only", "r1", "r2", "r3"))
        val rules = QuickPickDislikeRules(listOf(dislike), now)
        assertEquals(listOf("only"), rules.leadingSeeds(listOf(seed("only"))).map { it.id })
        assertEquals(listOf("free"), rules.leadingSeeds(listOf(seed("only"), seed("free"))).map { it.id })
        assertEquals(listOf("d"), rules.leadingSeeds(listOf(seed("d"))).map { it.id })

        val songs = listOf(seed("d"), seed("r1"), seed("a"), seed("r2"), seed("r3"))
        assertEquals(listOf("a", "r1", "r2"), rules.pickAllowed(songs, minimum = 3) { it }.map { it.id })
        assertEquals(listOf("a"), rules.pickAllowed(songs, minimum = 1) { it }.map { it.id })
    }

    @Test
    fun brokenDislikesAreIgnored() {
        assertEquals(emptyList<QuickPickDislike>(), decodeDislikes(null))
        assertEquals(emptyList<QuickPickDislike>(), decodeDislikes("{oops"))
        assertEquals(
            listOf(QuickPickDislike("a", "t|b", "b", 5L)),
            decodeDislikes("""[{"songId":"a","nameKey":"t|b","artist":"b","atMs":5,"new":1}]"""),
        )
    }

    private fun seed(
        id: String,
        title: String = "Seed $id",
    ) = QuickPickSeed(
        id = id,
        title = title,
        artistNames = ImmutableList.of(if (title.startsWith("Seed")) "Artist $id" else "Artist"),
        artistIds = ImmutableList.of(),
    )

    private fun song(
        id: String,
        title: String = "Title $id",
        artist: String = "Artist",
    ) = SongItem(id = id, title = title, artists = listOf(Artist(name = artist, id = null)), thumbnail = "")
}
