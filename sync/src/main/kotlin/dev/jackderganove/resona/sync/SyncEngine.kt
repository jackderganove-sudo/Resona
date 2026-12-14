package dev.jackderganove.resona.sync

/** What a platform provides to the sync engine (Room on Android, SQLite on desktop, GRDB on iPad). */
interface SyncStore {
    val device: DeviceInfo

    /** Recompute like/playlist sync state from the current library (see SyncMerge.track*). */
    fun refreshTracking(now: Long)

    fun likeStates(): Map<String, SyncLike>

    fun playlistStates(): Map<String, SyncPlaylist>

    /** Local plays/skips recorded after [cursor] (local sequence), plus the new cursor. */
    fun changesSince(cursor: Long): Pair<SyncBundle, Long>

    fun songs(ids: Collection<String>): List<SyncSong>

    /** Inserts songs that are missing locally; existing songs keep their data. */
    fun addSongs(songs: List<SyncSong>)

    /** Returns how many were new (uid not yet present). */
    fun addEvents(events: List<SyncEvent>): Int

    fun addSkips(skips: List<SyncSkip>): Int

    /** Applies winning likes to the library and stores them as the new sync state. */
    fun applyLikes(likes: List<SyncLike>)

    fun applyPlaylists(playlists: List<SyncPlaylist>)

    /** Concurrent changes merged in a round with [peer] (device name), for the conflict log. */
    fun logConflicts(peer: String, conflicts: List<SyncConflict>) {}

    /** Runs [block] in one transaction. */
    fun <T> transaction(block: () -> T): T = block()
}

object SyncEngine {
    /** Everything that goes out besides new plays: all like and playlist states plus their songs. */
    fun outgoing(store: SyncStore, cursor: Long): Pair<SyncBundle, Long> {
        val (changes, newCursor) = store.changesSince(cursor)
        val likes = store.likeStates().values.toList()
        val playlists = store.playlistStates().values.toList()
        val ids = LinkedHashSet<String>()
        changes.events.forEach { ids += it.songId }
        changes.skips.forEach { ids += it.songId }
        likes.filter { it.liked }.forEach { ids += it.songId }
        playlists.filter { !it.deleted }.forEach { ids += it.songIds }
        return changes.copy(songs = store.songs(ids), likes = likes, playlists = playlists) to newCursor
    }

    /**
     * Applies a received bundle. [since] = last sync with the sender (local clock); changes on
     * both sides after it are merged and logged (Long.MAX_VALUE = plain last-writer-wins).
     */
    fun apply(
        store: SyncStore,
        bundle: SyncBundle,
        since: Long = Long.MAX_VALUE,
        peer: String = "",
    ): SyncCounts =
        store.transaction {
            store.addSongs(bundle.songs)
            val events = store.addEvents(bundle.events)
            val skips = store.addSkips(bundle.skips)
            val likes = SyncMerge.resolveLikes(store.likeStates(), bundle.likes, since)
            store.applyLikes(likes.apply)
            val playlists = SyncMerge.resolvePlaylists(store.playlistStates(), bundle.playlists, since)
            store.applyPlaylists(playlists.apply)
            val conflicts = likes.conflicts + playlists.conflicts
            if (conflicts.isNotEmpty()) store.logConflicts(peer, conflicts)
            SyncCounts(events, skips, likes.apply.size, playlists.apply.size, conflicts.size)
        }

    /** Hub side of one sync round. */
    fun handle(
        hub: SyncStore,
        request: SyncRequest,
        now: Long = System.currentTimeMillis(),
        since: Long = Long.MAX_VALUE,
    ): SyncResponse {
        hub.refreshTracking(now)
        val applied = apply(hub, request.bundle, since, request.device.name)
        val (out, cursor) = outgoing(hub, request.since)
        return SyncResponse(hub.device, cursor, out, applied)
    }

    data class Result(
        val hub: DeviceInfo,
        val sent: SyncCounts,
        val received: SyncCounts,
        val hubCursor: Long,
        val localCursor: Long,
    )

    /**
     * Client side: send local changes since [localCursor], receive what the hub has since
     * [hubCursor], apply it. The caller stores the returned cursors for the next round.
     */
    fun syncWith(
        client: SyncStore,
        hubCursor: Long,
        localCursor: Long,
        now: Long = System.currentTimeMillis(),
        since: Long = Long.MAX_VALUE,
        send: (SyncRequest) -> SyncResponse,
    ): Result {
        client.refreshTracking(now)
        val (out, newLocal) = outgoing(client, localCursor)
        val response = send(SyncRequest(client.device, hubCursor, out))
        val received = apply(client, response.bundle, since, response.device.name)
        return Result(response.device, response.applied, received, response.cursor, newLocal)
    }
}
