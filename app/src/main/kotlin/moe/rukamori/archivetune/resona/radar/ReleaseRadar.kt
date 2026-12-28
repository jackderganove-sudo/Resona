/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.radar

import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

@Serializable
enum class RadarReleaseType { SINGLE, EP, ALBUM }

/** A release that YouTube Music already has. Dates are epoch days. */
@Serializable
data class RadarRelease(
    val id: String,
    val playlistId: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val thumbnail: String,
    val explicit: Boolean = false,
    val type: RadarReleaseType,
    val releasedOn: Long,
    /** Turned up after the artist's first check and was not looked at yet. */
    val isNew: Boolean = false,
    val notified: Boolean = false,
)

/** An announced release from ListenBrainz (MusicBrainz data); it cannot be played yet. */
@Serializable
data class RadarUpcoming(
    val id: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val cover: String? = null,
    val type: RadarReleaseType? = null,
    val releasedOn: Long,
)

@Serializable
data class RadarState(
    /** Time of the last finished check in ms, 0 = never. */
    val checkedAt: Long = 0,
    val artistCount: Int = 0,
    /** Artists whose releases were read at least once: only their later releases count as new. */
    val knownArtists: Set<String> = emptySet(),
    /** Everyone followed at the last check, readable or not. */
    val followedArtists: Set<String> = emptySet(),
    /** Releases that were looked up and are too old for the radar. */
    val oldReleases: Set<String> = emptySet(),
    val releases: List<RadarRelease> = emptyList(),
    val upcoming: List<RadarUpcoming> = emptyList(),
)

/** One entry of the global list of coming releases. */
data class AnnouncedRelease(
    val id: String,
    val title: String,
    val artistCredit: String,
    val cover: String?,
    val type: RadarReleaseType?,
    val releasedOn: Long,
)

/** The rules of the release radar, without Android or network. */
object ReleaseRadar {
    /** How long a release stays on the radar. */
    const val WINDOW_DAYS = 60L

    /** Older finds are shown, but not announced in a notification. */
    private const val NOTIFY_DAYS = 14L

    private const val MAX_ARTISTS = 120

    private const val STALE_AFTER_MS = 24L * 60 * 60 * 1000

    /** Following several artists one after the other must not start a check each time. */
    private const val RECHECK_AFTER_MS = 10L * 60 * 1000

    /** The artists heard most come first, then the followed ones. */
    fun <T> pickArtists(
        mostPlayed: List<T>,
        followed: List<T>,
        id: (T) -> String,
    ): List<T> = (mostPlayed + followed).filter { id(it).startsWith("UC") }.distinctBy(id).take(MAX_ARTISTS)

    fun oldestDay(today: LocalDate): LocalDate = today.minusDays(WINDOW_DAYS)

    /** YouTube Music only tells the year in its lists; unknown years have to be looked up. */
    fun mayBeRecent(
        year: Int?,
        today: LocalDate,
    ): Boolean = year == null || year >= oldestDay(today).year

    fun typeOf(trackCount: Int): RadarReleaseType =
        when {
            trackCount <= 3 -> RadarReleaseType.SINGLE
            trackCount <= 6 -> RadarReleaseType.EP
            else -> RadarReleaseType.ALBUM
        }

    private val releasedOn = Regex("""Released on:\s*(\d{4}-\d{2}-\d{2})""")
    private val shortDate = Regex("""[A-Z][a-z]{2} \d{1,2}, \d{4}""")
    private val ago = Regex("""(\d+) (minute|hour|day)s? ago""")
    private val shortDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    /**
     * Release day of a song from its English YouTube page: the label's own date in the
     * description, else the upload date ("Oct 15, 2026", "Premiered 5 hours ago").
     */
    fun parseDate(
        description: String?,
        dateText: String?,
        today: LocalDate,
    ): LocalDate? {
        try {
            description?.let(releasedOn::find)?.let { return LocalDate.parse(it.groupValues[1]) }
            dateText?.let(shortDate::find)?.let { return LocalDate.parse(it.value, shortDateFormat) }
        } catch (_: DateTimeParseException) {
            return null
        }
        return dateText?.let(ago::find)?.let {
            if (it.groupValues[2] == "day") today.minusDays(it.groupValues[1].toLong()) else today
        }
    }

    private val marks = Regex("""\p{M}+""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    fun normalize(name: String): String =
        Normalizer
            .normalize(name, Normalizer.Form.NFKD)
            .replace(marks, "")
            .lowercase(Locale.ROOT)
            .replace(separators, " ")
            .trim()

    private val creditSeparators = Regex("""\s*(?:,|&|\+|;|\bfeat\.?|\bft\.?|\bx\b|\bvs\.?)\s*""", RegexOption.IGNORE_CASE)

    /** Coming releases by [artists] (id to name). Names have to be equal, so "Nina" does not find "Nina Chuba". */
    fun matchUpcoming(
        announced: List<AnnouncedRelease>,
        artists: Map<String, String>,
        today: LocalDate,
    ): List<RadarUpcoming> {
        val byName =
            artists.entries
                .reversed()
                .associate { normalize(it.value) to it }
                .minus("")
        return announced
            .asSequence()
            .filter { it.releasedOn > today.toEpochDay() }
            .mapNotNull { release ->
                val names = listOf(release.artistCredit) + release.artistCredit.split(creditSeparators)
                val artist = names.firstNotNullOfOrNull { byName[normalize(it)] } ?: return@mapNotNull null
                RadarUpcoming(
                    id = release.id,
                    title = release.title,
                    artistId = artist.key,
                    artistName = release.artistCredit,
                    cover = release.cover,
                    type = release.type,
                    releasedOn = release.releasedOn,
                )
            }.distinctBy { it.artistId to normalize(it.title) }
            .sortedBy { it.releasedOn }
            .toList()
    }

    /**
     * The state after a check. [readArtists] are the artists whose releases could be read this
     * time; everything else keeps what it had, so a failed request never empties the radar.
     */
    fun merge(
        old: RadarState,
        found: List<RadarRelease>,
        foundOld: Set<String>,
        readArtists: Set<String>,
        blockedArtists: Set<String>,
        upcoming: List<RadarUpcoming>?,
        artistCount: Int,
        today: LocalDate,
        now: Long,
    ): RadarState {
        val oldest = oldestDay(today).toEpochDay()
        val releases =
            (old.releases + found.map { it.copy(isNew = it.artistId in old.knownArtists) })
                .filter { it.releasedOn >= oldest && it.artistId !in blockedArtists }
                .distinctBy { it.id }
                .sortedByDescending { it.releasedOn }
        val expired = old.releases.filter { it.releasedOn < oldest }.map { it.id }
        val outNow = releases.map { it.artistId to normalize(it.title) }.toSet()
        return RadarState(
            checkedAt = now,
            artistCount = artistCount,
            knownArtists = old.knownArtists + readArtists,
            oldReleases = old.oldReleases + foundOld + expired,
            releases = releases,
            upcoming =
                (upcoming ?: old.upcoming).filter {
                    it.releasedOn > today.toEpochDay() &&
                        it.artistId !in blockedArtists &&
                        (it.artistId to normalize(it.title)) !in outNow
                },
        )
    }

    /** What the next notification announces. */
    fun toAnnounce(
        state: RadarState,
        today: LocalDate,
    ): List<RadarRelease> {
        val days = today.minusDays(NOTIFY_DAYS).toEpochDay()..today.toEpochDay()
        return state.releases.filter { it.isNew && !it.notified && it.releasedOn in days }
    }

    /** True when the result is a day old, or when somebody was followed since (such as after signing in). */
    fun isDue(
        state: RadarState,
        followed: Set<String>,
        now: Long,
    ): Boolean {
        val age = now - state.checkedAt
        // A clock that was set back counts as old too.
        if (age !in 0 until STALE_AFTER_MS) return true
        return age >= RECHECK_AFTER_MS && !state.followedArtists.containsAll(followed)
    }
}
