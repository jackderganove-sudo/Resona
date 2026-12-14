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

    // ---- concurrent changes (round 19 completion) ----
    //
    // "since" = when this device last synced with the peer. A playlist that both sides changed
    // after that is a conflict: instead of last-writer-wins the versions are merged so that
    // nothing is lost (songs of both kept, delete only if both deleted). The merge is symmetric
    // (order by changedAt, not by local/remote) and stamped max+1, so both sides converge.

    private fun content(p: SyncPlaylist) = Triple(p.deleted, if (p.deleted) "" else p.name, if (p.deleted) emptyList() else p.songIds)

    private fun newerFirst(a: SyncPlaylist, b: SyncPlaylist): Pair<SyncPlaylist, SyncPlaylist> =
        if (a.changedAt > b.changedAt || (a.changedAt == b.changedAt && tieKey(a) >= tieKey(b))) a to b else b to a

    /** Merge of two concurrent versions of one playlist. */
    fun mergePlaylist(a: SyncPlaylist, b: SyncPlaylist): SyncPlaylist {
        val (newer, older) = newerFirst(a, b)
        val stamp = maxOf(a.changedAt, b.changedAt) + 1
        if (newer.deleted && older.deleted) return newer.copy(changedAt = stamp)
        val base = if (newer.deleted) older else newer
        val other = if (base === newer) older else newer
        val songs = LinkedHashSet(base.songIds)
        if (!other.deleted) songs += other.songIds
        return SyncPlaylist(base.id, base.name, songs.toList(), stamp, deleted = false)
    }

    data class Resolved<T>(val apply: List<T>, val conflicts: List<SyncConflict>)

    fun resolvePlaylists(local: Map<String, SyncPlaylist>, remote: List<SyncPlaylist>, since: Long): Resolved<SyncPlaylist> {
        val apply = ArrayList<SyncPlaylist>()
        val conflicts = ArrayList<SyncConflict>()
        for (r in remote) {
            val l = local[r.id]
            val concurrent = l != null && content(l) != content(r) && l.changedAt > since && r.changedAt > since
            if (!concurrent) {
                if (playlistWins(r, l)) apply += r
                continue
            }
            l!!
            val m = mergePlaylist(l, r)
            val lww = if (playlistWins(r, l)) r else l
            when {
                content(m) == content(lww) -> if (lww === r) apply += r
                else -> {
                    apply += m
                    // last-writer-wins would have dropped something: logged
                    conflicts += SyncConflict("playlist", m.id, m.name, if (l.deleted || r.deleted) "kept" else "merged")
                }
            }
        }
        return Resolved(apply, conflicts)
    }

    /** Likes stay last-writer-wins; a like/unlike on both sides since [since] is logged where it lost. */
    fun resolveLikes(local: Map<String, SyncLike>, remote: List<SyncLike>, since: Long): Resolved<SyncLike> {
        val apply = winningLikes(local, remote)
        val conflicts =
            remote.groupBy { it.songId }.values.map { list -> list.maxWith(compareBy<SyncLike>({ it.changedAt }, { it.liked })) }
                .mapNotNull { r ->
                    val l = local[r.songId] ?: return@mapNotNull null
                    if (l.liked == r.liked || l.changedAt <= since || r.changedAt <= since) return@mapNotNull null
                    // logged on the device whose own change was overruled (once per conflict)
                    if (!likeWins(r, l)) return@mapNotNull null
                    SyncConflict("like", r.songId, r.songId, if (r.liked) "liked" else "unliked")
                }
        return Resolved(apply, conflicts)
    }
}
