/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.songtree

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import moe.rukamori.archivetune.resona.amll.AmllMatching
import kotlin.math.abs
import kotlin.math.log10

/** What to look up. [recordingId] is set when the song was opened from another tree. */
data class SongTreeQuery(
    val title: String,
    val artist: String,
    val durationSeconds: Int = 0,
    val recordingId: String? = null,
)

/** [id] is null for stand-ins such as "[traditional]", which lead nowhere. */
@Serializable
data class TreePerson(
    val id: String?,
    val name: String,
)

@Serializable
data class TreeSong(
    val recordingId: String,
    val title: String,
    val artist: String,
    val year: Int? = null,
    val listens: Long = 0,
    val wrote: Boolean = false,
    val produced: Boolean = false,
)

/** A song of a family tree, all of it from MusicBrainz. */
@Serializable
data class SongTree(
    val recordingId: String,
    val title: String,
    val artist: String,
    val year: Int? = null,
    val writers: List<TreePerson> = emptyList(),
    val producers: List<TreePerson> = emptyList(),
    /** Only for covers: what was recorded first, as far as MusicBrainz knows. */
    val earliest: TreeSong? = null,
    val samples: List<TreeSong> = emptyList(),
    val sampledBy: List<TreeSong> = emptyList(),
    val covers: List<TreeSong> = emptyList(),
) {
    val isEmpty: Boolean
        get() =
            writers.isEmpty() && producers.isEmpty() && earliest == null &&
                samples.isEmpty() && sampledBy.isEmpty() && covers.isEmpty()
}

/** One answer about a recording, with what is needed for the next request. */
internal data class RecordingDetails(
    val tree: SongTree,
    val artistIds: Set<String>,
    val workId: String?,
    val isCover: Boolean,
    /** Works this one is based on, by id; MusicBrainz does not say here who performs them. */
    val basedOn: Map<String, String>,
)

/** A work somebody wrote, with the recordings of it. */
internal data class WrittenWork(
    val title: String,
    val recordingIds: List<String>,
)

/** Reads MusicBrainz' answers. No network, no Android. */
internal object SongTreeRules {
    /** Songs further apart than this are different versions, or the title is a coincidence. */
    private const val MAX_LENGTH_DIFFERENCE = 30
    private const val MAX_SONGS = 50

    private val videoWords =
        Regex(
            """\s*[(\[][^)\]]*\b(?:official|offizielle[rs]?|video|audio|lyrics?|visuali[sz]er|remaster(?:ed)?|explicit|feat|ft|prod|hd|4k)\b[^)\]]*[)\]]""",
            RegexOption.IGNORE_CASE,
        )
    private val featuring = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val remaster = Regex("""\s+[-–—]\s+[^-–—]*\bremaster(?:ed)?\b.*$""", RegexOption.IGNORE_CASE)
    private val topic = Regex("""\s+-\s+Topic$""")
    private val quoted = Regex("""^["„“”]([^"„“”]+)["“”]$""")
    private val luceneSpecial = Regex("""(["\\])""")

    fun cleanArtist(artist: String): String = artist.replace(topic, "").trim()

    /** "Artist - Title (Official Video) [feat. X]" → "Title"; words for another version stay. */
    fun cleanTitle(
        title: String,
        artist: String,
    ): String {
        val stripped = title.replace(videoWords, "").replace(featuring, "").replace(remaster, "").trim()
        val parts = stripped.split(Regex("""\s+[-–—]\s+"""), limit = 2)
        val withoutArtist =
            if (parts.size == 2 && AmllMatching.artistMatches(cleanArtist(artist), listOf(parts[0]))) parts[1].trim() else stripped
        return withoutArtist.replace(quoted, "$1").ifBlank { title.trim() }
    }

    fun searchQuery(query: SongTreeQuery): String {
        val artist = cleanArtist(query.artist)
        return "recording:\"${escape(cleanTitle(query.title, artist))}\" AND artist:\"${escape(artist)}\""
    }

    private fun escape(text: String) = text.replace(luceneSpecial, "\\\\$1")

    private fun normalize(text: String) = AmllMatching.normalize(text)

    /** Equal without brackets and punctuation, and the same kind of version ("live", "remix"). */
    fun sameTitle(
        a: String,
        b: String,
    ): Boolean = AmllMatching.titleScore(a, b) > 0.0

    /** Whether a YouTube song or video is [song]; an upload by someone else counts when its title names the artist. */
    fun isSong(
        song: TreeSong,
        title: String,
        artists: List<String>,
    ): Boolean =
        sameTitle(cleanTitle(song.title, song.artist), cleanTitle(title, song.artist)) &&
            AmllMatching.artistMatches(song.artist, artists + listOfNotNull(title.substringBefore(" - ", "").ifBlank { null }))

    /**
     * The recordings that can be the song, best first. Popular songs are in MusicBrainz dozens of times;
     * the entry most people hear is the one with the credits, so [listens] counts most.
     */
    fun candidates(
        query: SongTreeQuery,
        recordings: List<JsonObject>,
        listens: Map<String, Long> = emptyMap(),
    ): List<String> {
        val artist = cleanArtist(query.artist)
        val title = cleanTitle(query.title, artist)
        val wantedVersion = AmllMatching.versionWordsIn(title)
        return recordings
            .mapNotNull { recording ->
                val id = recording.text("id") ?: return@mapNotNull null
                val name = recording.text("title") ?: return@mapNotNull null
                if (!sameTitle(title, name) || !isBy(artist, recording)) return@mapNotNull null
                // "live, 2011-04-17: Coachella" is only in the note, not in the title.
                val extraVersion = AmllMatching.versionWordsIn(recording.text("disambiguation").orEmpty()) - wantedVersion
                val seconds = (recording.long("length") ?: 0) / 1000
                val difference = if (seconds > 0 && query.durationSeconds > 0) abs(seconds - query.durationSeconds) else null
                val score =
                    (if (extraVersion.isNotEmpty()) -60 else 0) +
                        (if (recording.text("video") == "true") -25 else 0) +
                        when {
                            difference == null -> 0
                            difference <= 3 -> 25
                            difference <= 10 -> 12
                            difference <= MAX_LENGTH_DIFFERENCE -> 0
                            else -> -15
                        } +
                        (log10(1.0 + (listens[id] ?: 0)) * 10).toInt() +
                        // Well kept entries are on many releases.
                        recording.objects("releases").size.coerceAtMost(15)
                id to score
            }.sortedByDescending { it.second }
            .map { it.first }
    }

    private fun isBy(
        artist: String,
        recording: JsonObject,
    ): Boolean {
        val wanted = normalize(artist)
        if (wanted.isEmpty()) return false
        val names = recording.objects("artist-credit").flatMap { listOf(it.text("name"), it.obj("artist")?.text("name")) }
        // The whole credit too: "Simon & Garfunkel" can be one name or two.
        return (names + artistName(recording)).any { it != null && normalize(it) == wanted }
    }

    fun artistName(recording: JsonObject): String =
        recording.objects("artist-credit").joinToString("") { it.text("name").orEmpty() + it.text("joinphrase").orEmpty() }

    private fun artistIds(recording: JsonObject): Set<String> =
        recording.objects("artist-credit").mapNotNull { it.obj("artist")?.text("id") }.toSet()

    fun details(recording: JsonObject): RecordingDetails? {
        val id = recording.text("id") ?: return null
        val relations = recording.objects("relations")
        val performance = relations.firstOrNull { it.text("type") == "performance" && it.obj("work") != null }
        val work = performance?.obj("work")
        val workRelations = work?.objects("relations").orEmpty()
        return RecordingDetails(
            tree =
                SongTree(
                    recordingId = id,
                    title = recording.text("title").orEmpty(),
                    artist = artistName(recording),
                    year = year(recording),
                    writers = workRelations.filter(::isWriter).mapNotNull(::person).distinctBy { it.name },
                    producers = producers(relations),
                    samples = samples(relations, "forward"),
                    sampledBy = samples(relations, "backward"),
                ),
            artistIds = artistIds(recording),
            workId = work?.text("id"),
            isCover = performance?.has("cover") == true,
            basedOn =
                workRelations
                    .filter { it.text("type") == "based on" && it.text("direction") == "backward" }
                    .mapNotNull { it.obj("work") }
                    .mapNotNull { based -> based.text("id")?.let { it to based.text("title").orEmpty() } }
                    .toMap(),
        )
    }

    /** Adds what the other recordings of the same work say: covers, the earliest recording, and credits only an album version has. */
    fun withOtherRecordings(
        details: RecordingDetails,
        recordings: List<JsonObject>,
    ): SongTree {
        val tree = details.tree
        val own = recordings.filter { recording -> artistIds(recording).any { it in details.artistIds } }
        val others = recordings - own.toSet()

        fun JsonObject.performance() =
            objects("relations").firstOrNull { it.text("type") == "performance" && it.obj("work")?.text("id") == details.workId }

        // The title may differ ("Killing Me Softly" on the album), the kind of version may not.
        val version = AmllMatching.versionWordsIn(tree.title)
        val sameSong =
            own.filter { recording ->
                recording.performance()?.let { it.has("live") || it.has("medley") } == false &&
                    AmllMatching.versionWordsIn(recording.text("title").orEmpty() + " " + recording.text("disambiguation").orEmpty()) == version
            }
        val credits = sameSong.flatMap { it.objects("relations") }
        val years = sameSong.mapNotNull(::year) + listOfNotNull(tree.year)
        val year = years.minOrNull()
        // Not every cover is marked as one, so this is the earliest entry and not surely the original.
        val earliest =
            others
                .takeIf { details.isCover }
                .orEmpty()
                .filter { recording ->
                    recording.performance()?.let { it.has("cover") || it.has("live") || it.has("karaoke") || it.has("medley") } == false &&
                        AmllMatching.versionWordsIn(recording.text("title").orEmpty()).isEmpty()
                }.filter { recording -> year(recording)?.let { year == null || it <= year } == true }
                .minByOrNull { it.text("first-release-date").orEmpty() }
                ?.let(::song)
        val covers =
            others
                .filter { it.performance()?.let { link -> link.has("cover") && !link.has("karaoke") && !link.has("medley") } == true }
                .mapNotNull(::song)
                .filter { it.artist != earliest?.artist }
        return tree.copy(
            year = year,
            producers = (tree.producers + producers(credits)).distinctBy { it.name },
            samples = (tree.samples + samples(credits, "forward")).distinctBy(::songKey),
            sampledBy = (tree.sampledBy + samples(credits, "backward")).distinctBy(::songKey),
            earliest = earliest,
            covers = covers,
        )
    }

    /** Most heard first, one entry per artist for covers, so that reissues do not fill the list. */
    fun ranked(
        tree: SongTree,
        listens: Map<String, Long>,
    ): SongTree {
        fun List<TreeSong>.rank() = map { it.copy(listens = listens[it.recordingId] ?: 0) }.sortedByDescending { it.listens }
        return tree.copy(
            samples = tree.samples.rank(),
            sampledBy = tree.sampledBy.rank().take(MAX_SONGS),
            covers = tree.covers.rank().distinctBy { normalize(it.artist) }.take(MAX_SONGS),
        )
    }

    /** Recordings somebody produced. */
    fun produced(artist: JsonObject): List<TreeSong> =
        artist
            .objects("relations")
            .filter(::isProducer)
            .mapNotNull { it.obj("recording") }
            .mapNotNull(::song)
            .map { it.copy(produced = true) }

    fun written(
        personId: String,
        answer: JsonObject,
    ): List<WrittenWork> =
        answer.objects("works").mapNotNull { work ->
            val relations = work.objects("relations")
            if (relations.none { isWriter(it) && it.obj("artist")?.text("id") == personId }) return@mapNotNull null
            val recordings = relations.mapNotNull { it.obj("recording")?.text("id") }.distinct()
            WrittenWork(work.text("title").orEmpty(), recordings).takeIf { recordings.isNotEmpty() }
        }

    /** One list of both, most heard first; the same song on several releases counts once. */
    fun personSongs(
        produced: List<TreeSong>,
        written: List<TreeSong>,
        limit: Int = 100,
    ): List<TreeSong> =
        (produced + written)
            .groupBy(::songKey)
            .values
            .map { same ->
                val best = same.maxBy { it.listens }
                best.copy(
                    wrote = same.any { it.wrote },
                    produced = same.any { it.produced },
                    year = same.mapNotNull { it.year }.minOrNull(),
                )
            }.sortedByDescending { it.listens }
            .take(limit)

    private fun songKey(song: TreeSong) = AmllMatching.baseTitle(song.title).ifEmpty { song.title } + "|" + normalize(song.artist)

    fun song(recording: JsonObject): TreeSong? {
        return TreeSong(
            recordingId = recording.text("id") ?: return null,
            title = recording.text("title")?.takeIf { it.isNotBlank() } ?: return null,
            artist = artistName(recording),
            year = year(recording),
        )
    }

    private fun year(recording: JsonObject): Int? = recording.text("first-release-date")?.take(4)?.toIntOrNull()

    private fun samples(
        relations: List<JsonObject>,
        direction: String,
    ): List<TreeSong> =
        relations
            .filter { it.text("type") == "samples material" && it.text("direction") == direction }
            .mapNotNull { it.obj("recording") }
            .mapNotNull(::song)
            .distinctBy(::songKey)

    private fun producers(relations: List<JsonObject>) = relations.filter(::isProducer).mapNotNull(::person).distinctBy { it.name }

    private fun isProducer(relation: JsonObject) = relation.text("type") == "producer" && !relation.has("executive")

    private fun isWriter(relation: JsonObject) = relation.text("type") in setOf("writer", "composer", "lyricist")

    private fun person(relation: JsonObject): TreePerson? {
        val artist = relation.obj("artist") ?: return null
        val name = artist.text("name")?.takeIf { it.isNotBlank() } ?: return null
        return TreePerson(id = artist.text("id").takeIf { !name.startsWith("[") }, name = name)
    }

    private fun JsonObject.has(attribute: String) =
        (this["attributes"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == attribute }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { element: JsonElement -> element as? JsonObject }

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
