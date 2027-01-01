/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.artistmap

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

@Immutable
data class MapArtist(
    val id: String,
    val name: String,
    val thumbnail: String?,
    val radio: WatchEndpoint? = null,
)

/** One bubble. Positions are in dp at zoom 1. */
@Immutable
data class MapNode(
    val artist: MapArtist,
    val x: Float,
    val y: Float,
    /** The artist whose tap brought this one up; null for the artists the map starts with. */
    val parent: String? = null,
) {
    val id get() = artist.id
}

/** Two artists that YouTube Music calls similar. */
@Immutable
data class MapLink(
    val a: String,
    val b: String,
)

/**
 * The artist map: who is on it, who is linked, and where everybody is.
 * Every change returns a new map with the bubbles already moved apart, so the screen only has to animate to it.
 */
@Immutable
class ArtistMap private constructor(
    /** In the order they came onto the map. */
    val nodes: Map<String, MapNode>,
    /** Everybody YouTube Music names for the artists opened so far, also those not on the map. */
    val similar: Map<String, List<MapArtist>>,
) {
    val links: List<MapLink> =
        similar
            .flatMap { (id, others) ->
                others.filter { id in nodes && it.id in nodes }.map { if (id < it.id) MapLink(id, it.id) else MapLink(it.id, id) }
            }.distinct()

    /** Similar artists of an opened artist that are not on the map. */
    fun hidden(id: String): List<MapArtist> = similar[id].orEmpty().filter { it.id !in nodes }

    /** Fills in what the artist's own page knows better, such as picture and radio. */
    fun withDetails(artist: MapArtist): ArtistMap {
        val node = nodes[artist.id] ?: return this
        val merged =
            artist.copy(
                name = artist.name.ifBlank { node.artist.name },
                thumbnail = node.artist.thumbnail ?: artist.thumbnail,
                radio = artist.radio ?: node.artist.radio,
            )
        return ArtistMap(nodes + (artist.id to node.copy(artist = merged)), similar)
    }

    /** Puts up to [maxNew] more similar artists around [id]. The opened artist itself does not move. */
    fun open(
        id: String,
        artists: List<MapArtist>,
        maxNew: Int = NEW_PER_TAP,
    ): ArtistMap {
        val center = nodes[id] ?: return this
        val list = artists.distinctBy { it.id }.filter { it.id != id }
        val added = list.filter { it.id !in nodes }.take(maxNew)
        val from = center.parent?.let(nodes::get)
        // Away from where the user came from; all around when there is no such side.
        val outwards = if (from == null) -PI / 2 else atan2((center.y - from.y).toDouble(), (center.x - from.x).toDouble())
        val arc = if (from == null) 2 * PI else PI * 1.2
        val step = if (from == null) arc / max(1, added.size) else arc / max(1, added.size - 1)
        val first = if (from == null || added.size == 1) outwards else outwards - arc / 2
        val placed =
            added.mapIndexed { index, artist ->
                val angle = first + index * step
                artist.id to
                    MapNode(
                        artist = artist,
                        x = center.x + LINK_LENGTH * cos(angle).toFloat(),
                        y = center.y + LINK_LENGTH * sin(angle).toFloat(),
                        parent = id,
                    )
            }
        return ArtistMap(nodes + placed, similar + (id to list))
            .withoutOldLeaves(keep = list.mapTo(mutableSetOf(id)) { it.id })
            .spread(fixed = id)
    }

    /** A very large map gets slow and hard to read: the oldest artists that were never opened leave first. */
    private fun withoutOldLeaves(keep: Set<String>): ArtistMap {
        val tooMany = nodes.size - MAX_NODES
        if (tooMany <= 0) return this
        val leaving =
            nodes.values
                .filter { it.parent != null && it.id !in similar && it.id !in keep }
                .take(tooMany)
                .mapTo(mutableSetOf()) { it.id }
        return ArtistMap(nodes.filterKeys { it !in leaving }, similar)
    }

    /** Pulls linked artists together, pushes everybody else apart, and ends with no two bubbles on top of each other. */
    private fun spread(fixed: String?): ArtistMap {
        val list = nodes.values.toList()
        val index = list.withIndex().associate { (i, node) -> node.id to i }
        val x = FloatArray(list.size) { list[it].x }
        val y = FloatArray(list.size) { list[it].y }
        val still = fixed?.let(index::get) ?: -1

        /** Moves two bubbles along their line; positive = apart. */
        fun push(
            i: Int,
            j: Int,
            amount: (Float) -> Float,
        ): Boolean {
            var dx = x[j] - x[i]
            var dy = y[j] - y[i]
            var distance = hypot(dx, dy)
            if (distance < 0.01f) {
                // Exactly on top of each other: any direction will do, but always the same one.
                dx = cos(i * 31f + j)
                dy = sin(i * 31f + j)
                distance = 1f
            }
            val move = amount(distance)
            if (move == 0f) return false
            val shareI = if (i == still) 0f else if (j == still) 1f else 0.5f
            x[i] -= dx / distance * move * shareI
            y[i] -= dy / distance * move * shareI
            x[j] += dx / distance * move * (1f - shareI)
            y[j] += dy / distance * move * (1f - shareI)
            return true
        }

        repeat(ROUNDS) { round ->
            val heat = 1f - round.toFloat() / ROUNDS
            for (i in x.indices) {
                for (j in i + 1 until x.size) {
                    push(i, j) { if (it < ROOM) (ROOM - it) * 0.12f * heat else 0f }
                }
            }
            links.forEach { link ->
                push(index.getValue(link.a), index.getValue(link.b)) { (LINK_LENGTH - it) * 0.06f * heat }
            }
        }
        for (round in 0 until MAX_TIDY_ROUNDS) {
            var moved = false
            for (i in x.indices) {
                for (j in i + 1 until x.size) {
                    if (push(i, j) { if (it < MIN_DISTANCE) MIN_DISTANCE - it + 0.5f else 0f }) moved = true
                }
            }
            if (!moved) break
        }
        return ArtistMap(list.withIndex().associate { (i, node) -> node.id to node.copy(x = x[i], y = y[i]) }, similar)
    }

    companion object {
        const val LINK_LENGTH = 130f

        /** Room for a bubble with its name below. */
        const val MIN_DISTANCE = 104f
        const val NEW_PER_TAP = 8
        const val MAX_NODES = 120
        private const val ROOM = 175f
        private const val ROUNDS = 220
        private const val MAX_TIDY_ROUNDS = 400
        private const val ISLAND_DISTANCE = 330f

        val EMPTY = ArtistMap(emptyMap(), emptyMap())

        /** One artist in the middle, or several on a ring that is higher than wide, like a phone. */
        fun start(artists: List<MapArtist>): ArtistMap {
            val all = artists.distinctBy { it.id }
            val radius = if (all.size < 2) 0.0 else ISLAND_DISTANCE / 2 / sin(PI / all.size)
            return ArtistMap(
                all
                    .mapIndexed { index, artist ->
                        val angle = -PI / 2 + index * 2 * PI / all.size
                        artist.id to MapNode(artist, (radius * 0.85 * cos(angle)).toFloat(), (radius * 1.2 * sin(angle)).toFloat())
                    }.toMap(),
                emptyMap(),
            )
        }
    }
}
