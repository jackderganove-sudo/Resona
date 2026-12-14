package dev.jackderganove.resona.sync

/**
 * Merge rules (pure, identical on all platforms):
 * - plays/skips: union by uid (deterministic ids → no duplicates)
 * - likes and playlists: last writer wins by changedAt; on a tie "liked" and the
 *   lexicographically larger name win, so both sides end up equal
 * Like/playlist changes are detected by comparing the current library with the last stored
 * sync state ([trackLikes], [trackPlaylists]); apps need no hooks in their UI code.
 */
object SyncMerge {
    fun likeWins(remote: SyncLike, local: SyncLike?): Boolean =
        local == null ||
            remote.changedAt > local.changedAt ||
            (remote.changedAt == local.changedAt && remote.liked && !local.liked)

    /** Remote likes that win against the local state (to apply locally). */
    fun winningLikes(local: Map<String, SyncLike>, remote: List<SyncLike>): List<SyncLike> =
        remote.groupBy { it.songId }.values.map { list -> list.maxWith(compareBy<SyncLike>({ it.changedAt }, { it.liked })) }
            .filter { likeWins(it, local[it.songId]) && it != local[it.songId] }

    fun playlistWins(remote: SyncPlaylist, local: SyncPlaylist?): Boolean =
        local == null ||
            remote.changedAt > local.changedAt ||
            (remote.changedAt == local.changedAt && remote != local && tieKey(remote) > tieKey(local))

    private fun tieKey(p: SyncPlaylist) = (if (p.deleted) "1" else "0") + p.name + "\u0000" + p.songIds.joinToString(",")

    fun winningPlaylists(local: Map<String, SyncPlaylist>, remote: List<SyncPlaylist>): List<SyncPlaylist> =
        remote.filter { playlistWins(it, local[it.id]) }

    /**
     * Updates the stored like state from the current library: newly liked songs get their like
     * time (or [now]), songs that are no longer liked get an "unliked" entry at [now].
     */
    fun trackLikes(stored: Map<String, SyncLike>, currentLiked: Map<String, Long?>, now: Long): Map<String, SyncLike> {
        val out = stored.toMutableMap()
        for ((id, likedAt) in currentLiked) {
            val s = stored[id]
            if (s == null || !s.liked) out[id] = SyncLike(id, true, maxOf(likedAt ?: now, (s?.changedAt ?: 0) + 1))
        }
        for ((id, s) in stored) {
            if (s.liked && id !in currentLiked) out[id] = SyncLike(id, false, maxOf(now, s.changedAt + 1))
        }
        return out
    }

    /** Same idea for playlists: content changed → changedAt = now; gone → tombstone. */
    fun trackPlaylists(stored: Map<String, SyncPlaylist>, current: List<Pair<String, Pair<String, List<String>>>>, now: Long): Map<String, SyncPlaylist> {
        val out = stored.toMutableMap()
        val ids = HashSet<String>()
        for ((id, content) in current) {
            ids += id
            val (name, songs) = content
            val s = stored[id]
            if (s == null || s.deleted || s.name != name || s.songIds != songs) {
                out[id] = SyncPlaylist(id, name, songs, maxOf(now, (s?.changedAt ?: 0) + 1))
            }
        }
        for ((id, s) in stored) {
            if (!s.deleted && id !in ids) out[id] = s.copy(deleted = true, changedAt = maxOf(now, s.changedAt + 1))
        }
        return out
    }
}
