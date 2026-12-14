package dev.jackderganove.resona.sync

/** In-memory SyncStore for tests: a "library" (liked set, playlists) plus tracking state. */
class MemoryStore(id: String, platform: String = "test") : SyncStore {
    override val device = DeviceInfo(id, "Gerät $id", platform)

    val songs = LinkedHashMap<String, SyncSong>()
    val events = ArrayList<Pair<Long, SyncEvent>>()
    val skips = ArrayList<Pair<Long, SyncSkip>>()
    private var seq = 0L

    // library as the app sees it
    val liked = LinkedHashMap<String, Long?>()
    val playlists = LinkedHashMap<String, Pair<String, List<String>>>()

    // sync tracking state
    private var likeState: Map<String, SyncLike> = emptyMap()
    private var playlistState: Map<String, SyncPlaylist> = emptyMap()

    val conflictLog = ArrayList<Pair<String, SyncConflict>>()

    override fun logConflicts(peer: String, conflicts: List<SyncConflict>) {
        conflicts.forEach { conflictLog += peer to it }
    }

    fun play(songId: String, ts: Long, played: Long) {
        songs.getOrPut(songId) { SyncSong(songId, "Titel $songId", "Nebelwald") }
        events += ++seq to SyncEvent(SyncIds.eventUid(songId, ts, played), songId, ts, played, 200_000)
    }

    override fun refreshTracking(now: Long) {
        likeState = SyncMerge.trackLikes(likeState, liked, now)
        playlistState = SyncMerge.trackPlaylists(playlistState, playlists.map { it.key to it.value }, now)
    }

    override fun likeStates() = likeState

    override fun playlistStates() = playlistState

    override fun changesSince(cursor: Long): Pair<SyncBundle, Long> =
        SyncBundle(events = events.filter { it.first > cursor }.map { it.second }, skips = skips.filter { it.first > cursor }.map { it.second }) to seq

    override fun songs(ids: Collection<String>) = ids.mapNotNull { songs[it] }

    override fun addSongs(songs: List<SyncSong>) = songs.forEach { this.songs.putIfAbsent(it.id, it) }

    override fun addEvents(events: List<SyncEvent>): Int {
        val have = this.events.map { it.second.uid }.toHashSet()
        val new = events.filter { have.add(it.uid) }
        new.forEach { this.events += ++seq to it }
        return new.size
    }

    override fun addSkips(skips: List<SyncSkip>): Int {
        val have = this.skips.map { it.second.uid }.toHashSet()
        val new = skips.filter { have.add(it.uid) }
        new.forEach { this.skips += ++seq to it }
        return new.size
    }

    override fun applyLikes(likes: List<SyncLike>) {
        val m = likeState.toMutableMap()
        for (l in likes) {
            if (l.liked) liked[l.songId] = l.changedAt else liked.remove(l.songId)
            m[l.songId] = l
        }
        likeState = m
    }

    override fun applyPlaylists(playlists: List<SyncPlaylist>) {
        val m = playlistState.toMutableMap()
        for (p in playlists) {
            if (p.deleted) this.playlists.remove(p.id) else this.playlists[p.id] = p.name to p.songIds
            m[p.id] = p
        }
        playlistState = m
    }
}
