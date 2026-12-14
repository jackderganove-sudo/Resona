package dev.jackderganove.resona.sync

import kotlinx.serialization.Serializable

/**
 * Wire format of the Resona home network sync, protocol 1 (see docs/sync-protocol.md).
 * Times are epoch milliseconds (UTC). Same JSON on Android, iPad and desktop.
 */
@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    /** "android", "ipad", "desktop" */
    val platform: String,
    val protocol: Int = SyncProtocol.VERSION,
    /** Port this device listens on (peers call back there); null for clients that do not listen. */
    val port: Int? = null,
)

@Serializable
data class SyncSong(
    val id: String,
    val title: String,
    val artists: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val thumbnail: String? = null,
    val source: String = "youtube",
)

/** One play from `event` (≥ history threshold). [uid] = [SyncIds.eventUid]. */
@Serializable
data class SyncEvent(
    val uid: String,
    val songId: String,
    val timestamp: Long,
    val playedMs: Long,
    val durationMs: Long? = null,
    val skipped: Boolean = false,
    val source: String = "youtube",
)

/** One play below the history threshold (`listen_skip`). [uid] = [SyncIds.skipUid]. */
@Serializable
data class SyncSkip(
    val uid: String,
    val songId: String,
    val timestamp: Long,
    val playedMs: Long,
    val durationMs: Long? = null,
    val source: String = "youtube",
)

/** Like state of a song, last writer wins by [changedAt]. */
@Serializable
data class SyncLike(
    val songId: String,
    val liked: Boolean,
    val changedAt: Long,
)

/** A local playlist (not YouTube playlists). Last writer wins by [changedAt]; deleted = tombstone. */
@Serializable
data class SyncPlaylist(
    val id: String,
    val name: String,
    val songIds: List<String>,
    val changedAt: Long,
    val deleted: Boolean = false,
)

@Serializable
data class SyncBundle(
    val songs: List<SyncSong> = emptyList(),
    val events: List<SyncEvent> = emptyList(),
    val skips: List<SyncSkip> = emptyList(),
    val likes: List<SyncLike> = emptyList(),
    val playlists: List<SyncPlaylist> = emptyList(),
)

/** Client → hub. [since] is the hub cursor from the last response (0 = everything). */
@Serializable
data class SyncRequest(
    val device: DeviceInfo,
    val since: Long,
    val bundle: SyncBundle,
)

@Serializable
data class SyncCounts(
    val events: Int = 0,
    val skips: Int = 0,
    val likes: Int = 0,
    val playlists: Int = 0,
    /** Concurrent changes that were merged (see SyncMerge.resolvePlaylists / resolveLikes). */
    val conflicts: Int = 0,
)

/**
 * One concurrent change, for the conflict log shown in all three apps. [kind] "playlist" or
 * "like"; [id] playlist or song id; [name] playlist name or song id; [resolution]:
 * "merged" (songs of both versions kept), "kept" (deleted on one device, changed on the
 * other: the playlist stays), "liked" / "unliked" (the newer like state won).
 */
@Serializable
data class SyncConflict(
    val kind: String,
    val id: String,
    val name: String,
    val resolution: String,
)

/** Hub → client: what the client lacks plus the new cursor; [applied] = what the hub took over. */
@Serializable
data class SyncResponse(
    val device: DeviceInfo,
    val cursor: Long,
    val bundle: SyncBundle,
    val applied: SyncCounts,
)

/** Encrypted envelope around every request/response body. */
@Serializable
data class SyncEnvelope(
    val v: Int = SyncProtocol.VERSION,
    val device: String,
    val time: Long,
    val nonce: String,
    val data: String,
)
