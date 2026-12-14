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

    fun apply(store: SyncStore, bundle: SyncBundle): SyncCounts =
        store.transaction {
            store.addSongs(bundle.songs)
            val events = store.addEvents(bundle.events)
            val skips = store.addSkips(bundle.skips)
            val likes = SyncMerge.winningLikes(store.likeStates(), bundle.likes)
            store.applyLikes(likes)
            val playlists = SyncMerge.winningPlaylists(store.playlistStates(), bundle.playlists)
            store.applyPlaylists(playlists)
            SyncCounts(events, skips, likes.size, playlists.size)
        }

    /** Hub side of one sync round. */
    fun handle(hub: SyncStore, request: SyncRequest, now: Long = System.currentTimeMillis()): SyncResponse {
        hub.refreshTracking(now)
        val applied = apply(hub, request.bundle)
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
        send: (SyncRequest) -> SyncResponse,
    ): Result {
        client.refreshTracking(now)
        val (out, newLocal) = outgoing(client, localCursor)
        val response = send(SyncRequest(client.device, hubCursor, out))
        val received = apply(client, response.bundle)
        return Result(response.device, response.applied, received, response.cursor, newLocal)
    }
}
