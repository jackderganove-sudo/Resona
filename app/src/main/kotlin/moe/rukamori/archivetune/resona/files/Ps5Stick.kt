/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.files

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.documentfile.provider.DocumentFile
import androidx.media3.exoplayer.offline.Download
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.playback.DownloadUtil
import moe.rukamori.archivetune.resona.lossless.LosslessFiles
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.utils.isLocalMediaId

/**
 * "PS5 stick" (round 12, point 4): chosen playlists are mirrored to a USB
 * stick as Music/<Playlist>/<Nr> - <Artist> - <Title>.m4a (exFAT/FAT32, the
 * PS5 media player reads AAC), copied from the downloads-as-files folder, with
 * the same manifest format (Music/.resona-sync.json). A song with an imported
 * FLAC gets that file unchanged (best quality, can be switched off). Unchanged files are not
 * written again, files the manifest doesn't know are never touched, the stick
 * gets no .nomedia.
 */
object Ps5Stick {
    private const val TAG = "ResonaStick"
    private const val PREFS = "resona_stick"
    private const val KEY_TREE = "tree"
    private const val KEY_NAME = "tree_name"
    private const val KEY_PLAYLISTS = "playlists"
    private const val KEY_FLAT = "flat"
    private const val KEY_FORMAT = "format"
    private const val KEY_LOSSLESS = "lossless"
    private const val KEY_COMPRESS = "compress_if_full"
    // v2: the PS5 shows no covers for USB music in any variant (test 15.11.) → off by default;
    // a new key so the test folders go away on the next sync for everyone.
    private const val KEY_COVER_TEST = "cover_test_v2"
    const val COVER_TEST = "Cover-Test"
    const val COVER_TEST_B = "Cover-Test b folder.jpg"
    const val COVER_TEST_C = "Cover-Test c cover.jpg"
    const val MANIFEST = ".resona-sync.json"
    const val MUSIC = "Music"
    const val CHANNEL = "resona_stick"
    private const val NOTIFY_ASK = 0x5E51
    const val NOTIFY_PROGRESS = 0x5E52
    const val NOTIFY_RESULT = NOTIFY_PROGRESS + 1
    const val ACTION_SYNC = "dev.jackderganove.resona.STICK_SYNC"
    private const val WORK = "resona_stick_sync"
    private const val WORK_ATTACHED = "resona_stick_attached"
    private const val SPACE_PROBE = ".resona-space"
    const val KEY_ALLOW_DROP = "allow_drop"

    /** [etaSeconds]: remaining time from the speed so far (round 12), null until known. */
    data class Progress(val done: Int, val total: Int, val bytes: Long, val totalBytes: Long, val phase: Phase, val etaSeconds: Long? = null, val compressed: Int = 0, val failed: Int = 0)

    enum class Phase { LOADING_MISSING, COPYING, DONE, CANCELLED, FAILED, NO_SPACE, UNPLUGGED }

    data class Preview(
        val steps: List<FileStep>,
        val manifest: ResonaManifest,
        val missing: List<String>,
        val bytesNeeded: Long,
        val freeBytes: Long?,
        val droppedFolders: List<String>,
        /** Songs whose imported file goes on the stick as it is. */
        val direct: Map<String, DirectFile> = emptyMap(),
        /** Songs with a lossless file that go on the stick compressed. */
        val compressed: Int = 0,
    )

    /** [convert]: written in the usual compressed format, because the file itself does not fit. */
    data class DirectFile(val uri: Uri, val extension: String, val bytes: Long, val convert: Boolean = false)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun tree(context: Context): Uri? = prefs(context).getString(KEY_TREE, null)?.let(Uri::parse)

    fun setTree(context: Context, uri: Uri?) = prefs(context).edit().putString(KEY_TREE, uri?.toString()).remove(KEY_NAME).apply()

    fun playlists(context: Context): Set<String> = prefs(context).getStringSet(KEY_PLAYLISTS, emptySet()).orEmpty()

    fun setPlaylists(context: Context, ids: Set<String>) = prefs(context).edit().putStringSet(KEY_PLAYLISTS, ids).apply()

    fun flat(context: Context): Boolean = prefs(context).getBoolean(KEY_FLAT, false)

    fun setFlat(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_FLAT, value).apply()

    /** "m4a" (AAC, default) or "mp3" (320 kbit/s CBR, ID3v2.3). */
    fun format(context: Context): String = prefs(context).getString(KEY_FORMAT, "m4a") ?: "m4a"

    fun setFormat(context: Context, value: String) = prefs(context).edit().putString(KEY_FORMAT, value).apply()

    /** Imported FLAC files instead of the downloads where there is one (default on). */
    fun lossless(context: Context): Boolean = prefs(context).getBoolean(KEY_LOSSLESS, true)

    fun setLossless(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_LOSSLESS, value).apply()

    /** Least played songs compressed when the stick is too small for all lossless files (default on). */
    fun compressIfFull(context: Context): Boolean = prefs(context).getBoolean(KEY_COMPRESS, true)

    fun setCompressIfFull(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_COMPRESS, value).apply()

    /** Extension of an imported file on the stick; null = a format the PS5 does not read from USB (WAV, OGG …). */
    internal fun directExtension(mimeType: String): String? {
        val type = mimeType.lowercase(java.util.Locale.ROOT).substringBefore(';').trim().substringAfterLast('/')
        return when (type) {
            "flac", "x-flac" -> "flac"
            "mpeg", "mp3", "x-mp3" -> "mp3"
            "mp4", "m4a", "x-m4a", "mp4a-latm", "alac" -> "m4a"
            else -> null
        }
    }

    /** Extra folders with one song in several cover variants (until the PS5 test says which works). */
    fun coverTest(context: Context): Boolean = prefs(context).getBoolean(KEY_COVER_TEST, false)

    fun setCoverTest(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_COVER_TEST, value).apply()

    /** Name of the chosen stick, null only if none is chosen. Unplugged it has no name, so the last one is kept. */
    fun stickName(context: Context): String? {
        val tree = tree(context) ?: return null
        val name = DocumentFile.fromTreeUri(context, tree)?.name
        if (name != null) {
            prefs(context).edit().putString(KEY_NAME, name).apply()
            return name
        }
        return prefs(context).getString(KEY_NAME, null) ?: volume(context) ?: MUSIC
    }

    /** The chosen folder can be read now (stick plugged in, or a folder on the phone). */
    fun isReachable(context: Context): Boolean = tree(context)?.let { DocumentFile.fromTreeUri(context, it)?.exists() } == true

    private fun music(context: Context, create: Boolean): DocumentFile? {
        val root = tree(context)?.let { DocumentFile.fromTreeUri(context, it) } ?: return null
        if (!root.canWrite()) return null
        return root.findFile(MUSIC)?.takeIf { it.isDirectory } ?: if (create) root.createDirectory(MUSIC) else null
    }

    /**
     * Round 12: each folder of the stick is listed once per sync. findFile() lists the whole
     * folder through the storage provider on every call – per file that grew quadratically
     * (200 songs → 40 000 rows for a single sync).
     */
    private class StickDirs(private val music: DocumentFile) {
        private val listings = HashMap<String, HashMap<String, DocumentFile>>()

        private fun listing(folder: String): HashMap<String, DocumentFile> =
            listings.getOrPut(folder) {
                val dir = if (folder.isEmpty()) music else listing("")[folder]?.takeIf { it.isDirectory }
                dir?.listFiles()?.associateByTo(HashMap()) { it.name.orEmpty() } ?: HashMap()
            }

        fun folder(name: String, create: Boolean): DocumentFile? {
            if (name.isEmpty()) return music
            listing("")[name]?.takeIf { it.isDirectory }?.let { return it }
            if (!create) return null
            return music.createDirectory(name)?.also { listing("")[name] = it; listings[name] = HashMap() }
        }

        fun find(path: String): DocumentFile? = listing(path.substringBeforeLast('/', ""))[path.substringAfterLast('/')]

        fun remember(path: String, file: DocumentFile) {
            listing(path.substringBeforeLast('/', ""))[path.substringAfterLast('/')] = file
        }

        fun forget(path: String) {
            listing(path.substringBeforeLast('/', "")).remove(path.substringAfterLast('/'))
        }

        fun delete(path: String) {
            find(path)?.delete()
            forget(path)
        }

        fun renameFolder(from: String, to: String) {
            val dir = folder(from, create = false) ?: return
            if (dir.renameTo(to)) {
                listing("").remove(from)
                listing("")[to] = dir
                listings.remove(from)?.let { listings[to] = it }
            }
        }

        fun isEmptyFolder(name: String): Boolean = folder(name, create = false)?.let { listing(name).isEmpty() } ?: false
    }

    private fun resolve(base: DocumentFile, path: String): DocumentFile? {
        var at = base
        for (part in path.split('/').filter { it.isNotEmpty() }) at = at.findFile(part) ?: return null
        return at
    }

    /** Volume id of the stick from the tree's document id ("1234-ABCD:…"); null for the phone's own storage. */
    private fun volume(context: Context): String? {
        val tree = tree(context) ?: return null
        val volume = runCatching { DocumentsContract.getTreeDocumentId(tree).substringBefore(':') }.getOrNull()
        return volume?.takeUnless { it.isBlank() || it == "primary" }
    }

    /** Asked through the chosen folder: Android hides sticks on an adapter from the storage list of apps. */
    fun isPluggedIn(context: Context): Boolean = volume(context) != null && isReachable(context)

    /**
     * Android's page of this stick with its "Eject" button: only system apps may eject a volume
     * themselves (MOUNT_UNMOUNT_FILESYSTEMS). Falls back to the storage settings.
     */
    fun ejectIntent(context: Context): Intent {
        val page =
            volume(context)?.let {
                Intent("android.provider.action.DOCUMENT_ROOT_SETTINGS")
                    .setDataAndType(DocumentsContract.buildRootUri("com.android.externalstorage.documents", it), DocumentsContract.Root.MIME_TYPE_ITEM)
            }?.takeIf { it.resolveActivity(context.packageManager) != null }
        return (page ?: Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Free space of the stick, null if unknown or for a folder on the phone. */
    fun freeBytes(context: Context): Long? {
        val volume = volume(context) ?: return null
        return runCatching { StatFs("/storage/$volume").availableBytes }.getOrNull() ?: freeBytesByFile(context)
    }

    /**
     * A stick on an adapter has no path for apps (/storage/<id> is missing), only documents. Any open
     * file on it tells the free space: the top folder, our manifest or, before the first sync, a probe.
     */
    private fun freeBytesByFile(context: Context): Long? {
        val tree = tree(context) ?: return null
        fun free(uri: Uri): Long? =
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
                    val stat = Os.fstatvfs(file.fileDescriptor)
                    stat.f_bavail * (if (stat.f_frsize > 0) stat.f_frsize else stat.f_bsize)
                }
            }.getOrNull()
        free(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)))?.let { return it }
        music(context, create = false)?.findFile(MANIFEST)?.let { manifest -> free(manifest.uri)?.let { return it } }
        val probe = runCatching { DocumentFile.fromTreeUri(context, tree)?.createFile("application/octet-stream", SPACE_PROBE) }.getOrNull() ?: return null
        return free(probe.uri).also { runCatching { probe.delete() } }
    }

    private suspend fun wanted(context: Context, database: MusicDatabase): List<WantedPlaylist> {
        val selected = playlists(context)
        val playlists = database.allPlaylistsForDownloads().first().filter { it.playlist.id in selected }
        val maps = database.allPlaylistSongMapsForDownloads().first().groupBy { it.playlistId }
        return playlists.map { p ->
            WantedPlaylist(p.playlist.id, p.playlist.name, maps[p.playlist.id].orEmpty().sortedBy { it.position }.map { it.songId })
        }
    }

    private suspend fun oldManifest(context: Context): ResonaManifest {
        val music = music(context, create = false) ?: return ResonaManifest()
        val file = music.findFile(MANIFEST) ?: return ResonaManifest()
        return runCatching {
            context.contentResolver.openInputStream(file.uri)?.use { ResonaManifest.decode(it.readBytes().decodeToString()) }
        }.getOrNull() ?: ResonaManifest()
    }

    /**
     * The file that is copied unchanged instead of the download of [song]: the matching imported FLAC
     * (other lossless formats are not on Sony's list for USB music, so those songs keep the download),
     * or the imported file itself if the playlist contains one.
     */
    private suspend fun directFile(context: Context, database: MusicDatabase, losslessFiles: LosslessFiles, song: Song, lossless: Boolean): DirectFile? {
        val own = song.id.isLocalMediaId()
        val file = if (own) song else losslessFiles.takeIf { lossless }?.find(song.id)?.let { database.getSongById(it) }
        val format = file?.format ?: return null
        val extension = directExtension(format.mimeType)?.takeIf { own || it == "flac" } ?: return null
        if (!losslessFiles.isReadable(file.id)) return null
        val uri = Uri.parse(file.id)
        val bytes = DocumentFile.fromSingleUri(context, uri)?.length()?.takeIf { it > 0 } ?: format.contentLength
        return DirectFile(uri, extension, bytes)
    }

    /**
     * [old] with the real sizes of our files. A song that is gone or has another size than we wrote
     * (stick pulled out too early) counts as an old format and is written again in place, and so does
     * a FLAC with small blocks; each FLAC is only looked at once.
     */
    private fun withSizes(context: Context, old: ResonaManifest): ResonaManifest {
        val dirs = StickDirs(music(context, create = false) ?: return old)
        return old.copy(
            songs =
                old.songs.mapValues { (_, song) ->
                    val size = dirs.find(song.path)?.length() ?: 0
                    when {
                        size <= 0 || (song.size > 0 && song.size != size) -> song.copy(size = size, format = 0)
                        song.path.endsWith(".flac") && song.format == ResonaFileFormat.CURRENT ->
                            song.copy(size = size, format = if (dirs.find(song.path)?.let { hasSmallBlocks(context, it.uri) } == true) 0 else FLAC_CHECKED)
                        else -> song.copy(size = size)
                    }
                },
        )
    }

    /** Replaces lossless files in [direct] by compressed ones until everything fits; returns how many. */
    private suspend fun compressToFit(
        context: Context,
        deps: StickEntryPoint,
        playlists: List<WantedPlaylist>,
        known: Map<String, Song>,
        direct: MutableMap<String, DirectFile>,
        capacity: Long,
    ): Int {
        val files = deps.downloadFiles()
        val format = format(context)
        val bytesPerSecond = if (format == "mp3") MP3_BYTES_PER_SECOND else AAC_BYTES_PER_SECOND
        val copies = playlists.flatMap { it.songIds.distinct() }.groupingBy { it }.eachCount().filterKeys { it in known }
        val downloads = copies.keys.associateWith { id -> files.uriFor(id)?.let { DocumentFile.fromSingleUri(context, it)?.length() }?.takeIf { it > 0 } }
        fun compressedBytes(id: String): Long =
            downloads[id]?.takeIf { format != "mp3" }
                ?: known.getValue(id).song.duration.takeIf { it > 0 }?.let { it * bytesPerSecond + TAG_BYTES }
                ?: AVERAGE_SONG_BYTES
        val plays = deps.database().playsPerSong().associate { it.songId to it.plays }
        val (choice, fixed) = copies.keys.partition { direct[it]?.extension == "flac" }
        val compressed =
            StickSpace.compressed(
                songs = choice.map { StickSpace.Song(it, copies.getValue(it), direct.getValue(it).bytes, compressedBytes(it), plays[it] ?: 0) },
                otherBytes = fixed.sumOf { StickSpace.onStick(direct[it]?.bytes ?: compressedBytes(it)) * copies.getValue(it) },
                capacity = capacity,
            )
        for (id in compressed) {
            // The download if there is one, otherwise converted from the lossless file.
            if (downloads[id] != null) direct -= id else direct[id] = direct.getValue(id).copy(extension = format, bytes = compressedBytes(id), convert = true)
        }
        return compressed.size
    }

    /**
     * What a sync would do (shown before; dropped playlist folders are asked about).
     * [dropFolders]: deselected playlists make room.
     */
    suspend fun preview(context: Context, dropFolders: Boolean = true): Preview? = withContext(Dispatchers.IO) { plan(context, dropFolders) }

    private suspend fun plan(context: Context, dropFolders: Boolean): Preview? {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, StickEntryPoint::class.java)
        if (music(context, create = false) == null && tree(context) == null) return null
        val database = deps.database()
        val files = deps.downloadFiles()
        val playlists = wanted(context, database)
        val infos = HashMap<String, SongInfo>()
        val direct = HashMap<String, DirectFile>()
        val lossless = lossless(context)
        val losslessFiles = deps.losslessFiles()
        if (lossless) losslessFiles.awaitFiles()
        val known = LinkedHashMap<String, Song>()
        playlists.flatMap { it.songIds }.distinct().forEach { id ->
            val song = database.getSongById(id) ?: return@forEach
            val file = directFile(context, database, losslessFiles, song, lossless)
            // An imported file the PS5 can't read has no download either: left out.
            if (file == null && id.isLocalMediaId()) return@forEach
            if (file != null) direct[id] = file
            known[id] = song
        }
        val old = withSizes(context, oldManifest(context))
        val free = freeBytes(context)
        val keptFolders = if (dropFolders) emptySet() else old.folders.filterKeys { id -> playlists.none { it.id == id } }.values.toSet()
        val compressed =
            if (lossless && compressIfFull(context) && free != null) {
                val own = old.songs.values.filter { it.path.substringBefore('/') !in keptFolders }.sumOf { it.size }
                compressToFit(context, deps, playlists, known, direct, free + own)
            } else {
                0
            }
        for ((id, song) in known) {
            infos[id] = SongInfo(id, song.song.title, song.artists.joinToString(", ") { a -> a.name }, direct[id]?.extension)
        }
        val (planned, manifest) = ResonaFilePlan.plan(old, playlists, emptyList(), { infos[it] }, copiesPerPlaylist = true, flat = flat(context), extension = format(context))
        // Files in an older format (MediaMuxer's, which the PS5 refused) and damaged ones are copied again in place, after the moves.
        val touched = planned.filterIsInstance<FileStep.Add>().map { it.path }.toSet()
        val rewrite = manifest.songs.filter { (key, song) -> (old.songs[key]?.format ?: ResonaFileFormat.CURRENT) < ResonaFileFormat.CURRENT && song.path !in touched }
            .map { (key, song) -> FileStep.Add(key.substringAfter('/'), song.path) }
        val steps = planned + rewrite
        val adds = steps.filterIsInstance<FileStep.Add>()
        val missing = adds.map { it.songId }.distinct().filter { it !in direct && files.uriFor(it) == null }
        val bytes = adds.sumOf { add -> direct[add.songId]?.bytes ?: files.uriFor(add.songId)?.let { DocumentFile.fromSingleUri(context, it)?.length() } ?: AVERAGE_SONG_BYTES }
        // Files that go first make room (switching a full stick back to the small files).
        val removed = steps.filterIsInstance<FileStep.Delete>().map { it.path }.toSet() + rewrite.map { it.path }
        val renamed = steps.filterIsInstance<FileStep.RenameFolder>().associate { it.from to it.to }
        val droppedFolders = steps.filterIsInstance<FileStep.DeleteFolder>().map { it.folder }
        val freed =
            old.songs.values.filter { song ->
                val folder = song.path.substringBefore('/')
                val path = renamed[folder]?.let { "$it/${song.path.substringAfter('/')}" } ?: song.path
                path in removed || (dropFolders && '/' in song.path && folder in droppedFolders)
            }.sumOf { it.size }
        return Preview(steps, manifest, missing, bytes, free?.plus(freed), droppedFolders, direct, compressed)
    }

    /** Format of a FLAC on the stick whose block size is known to be fine (or can't be changed). */
    private const val FLAC_CHECKED = ResonaFileFormat.CURRENT + 1

    private const val AVERAGE_SONG_BYTES = 8L * 1024 * 1024
    private const val AAC_BYTES_PER_SECOND = 33_000L
    private const val MP3_BYTES_PER_SECOND = 40_500L
    private const val TAG_BYTES = 300_000L

    /** The sync itself (worker). Missing songs are downloaded and converted first. */
    suspend fun run(context: Context, allowDrop: Boolean, onProgress: (Progress) -> Unit = {}): Phase {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, StickEntryPoint::class.java)
        val files = deps.downloadFiles()
        // The source files first in the current format (old ones are written again).
        runCatching { files.upgradeNow() }
        var preview = preview(context, allowDrop) ?: return Phase.FAILED
        if (preview.missing.isNotEmpty()) {
            val all = deps.downloadUtil().downloads.value
            val titles = preview.missing.associateWith { id -> deps.database().getSongById(id)?.song?.title.orEmpty() }
            sendAddMissingDownloads(context, preview.missing.map { HeaderDownloadItem(id = it, title = titles[it].orEmpty()) }, all)
            // Wait until they are files (or give up after a while per song).
            val deadline = System.currentTimeMillis() + preview.missing.size * 90_000L
            while (System.currentTimeMillis() < deadline) {
                currentCoroutineContext().ensureActive()
                val left = preview.missing.count { files.uriFor(it) == null }
                val p = Progress(preview.missing.size - left, preview.missing.size, 0, 0, Phase.LOADING_MISSING)
                _progress.value = p
                onProgress(p)
                if (left == 0) break
                val failed = deps.downloadUtil().downloads.value.filterKeys { it in preview.missing }.values.count { it.state == Download.STATE_FAILED }
                if (failed >= left) break
                delay(3_000)
            }
            preview = preview(context, allowDrop) ?: return Phase.FAILED
        }
        val free = preview.freeBytes
        if (free != null && preview.bytesNeeded > free) {
            _progress.value = Progress(0, 0, 0, preview.bytesNeeded, Phase.NO_SPACE)
            return Phase.NO_SPACE
        }
        val music = music(context, create = true) ?: return Phase.FAILED
        // Deselected playlists' folders only go after a confirmation (settings); otherwise they stay as they are.
        if (!allowDrop && preview.droppedFolders.isNotEmpty()) {
            val old = oldManifest(context)
            val kept = old.songs.filterValues { it.path.substringBefore('/') in preview.droppedFolders }
            val keptFolders = old.folders.filterValues { it in preview.droppedFolders }
            preview =
                preview.copy(
                    steps = preview.steps.filter { it !is FileStep.DeleteFolder },
                    manifest = preview.manifest.copy(songs = preview.manifest.songs + kept, folders = preview.manifest.folders + keptFolders),
                )
        }
        val adds = preview.steps.count { it is FileStep.Add }
        var done = 0
        var bytes = 0L
        var failed = 0
        var unplugged = false
        val written = HashMap<String, Long>()
        val dirs = StickDirs(music)
        val oldSongs = oldManifest(context).songs.values
        val startedAt = System.currentTimeMillis()
        try {
            for (step in preview.steps) {
                currentCoroutineContext().ensureActive()
                if (unplugged) break
                runCatching {
                    when (step) {
                        is FileStep.RenameFolder -> dirs.renameFolder(step.from, step.to)
                        is FileStep.DeleteFolder -> {
                            oldSongs.filter { it.path.substringBefore('/') == step.folder }.forEach { dirs.delete(it.path) }
                            if (dirs.isEmptyFolder(step.folder)) dirs.folder(step.folder, create = false)?.delete()
                        }
                        is FileStep.Delete -> dirs.delete(step.path)
                        is FileStep.Move -> move(context, dirs, step.from, step.to)
                        is FileStep.Add -> {
                            val direct = preview.direct[step.songId]
                            val source = direct?.uri ?: files.uriFor(step.songId)
                            if (source == null) {
                                failed++
                            } else {
                                val began = System.currentTimeMillis()
                                val convert = direct?.convert ?: step.path.endsWith(".mp3")
                                val n =
                                    writeTwice(step.songId) {
                                        when {
                                            convert -> copyConverted(context, dirs, source, step.path, files.tagsFor(step.songId))
                                            step.path.endsWith(".flac") && hasSmallBlocks(context, source) -> copyReblocked(context, dirs, source, step.path)
                                            else -> copy(context, dirs, source, step.path)
                                        }
                                    }
                                bytes += n
                                if (n > 0) written[step.path] = n else failed++
                                // Pulled out in the middle: the remaining songs would only fail one by one.
                                if (n == 0L && !isReachable(context)) unplugged = true
                                val ms = System.currentTimeMillis() - began
                                Log.i(TAG, "stick write %s: %.1f MB in %.1f s (%.1f MB/s)".format(java.util.Locale.ROOT, step.songId, n / 1048576.0, ms / 1000.0, n / 1048576.0 / maxOf(ms / 1000.0, 0.001)))
                            }
                            done++
                            val p = Progress(done, adds, bytes, preview.bytesNeeded, Phase.COPYING, etaSeconds(startedAt, bytes, preview.bytesNeeded))
                            _progress.value = p
                            onProgress(p)
                        }
                    }
                }.onFailure { Log.w(TAG, "step ${step.javaClass.simpleName} failed: ${it.javaClass.simpleName}") }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            saveManifest(context, music, preview.manifest, written, preview.steps)
            _progress.value = Progress(done, adds, bytes, preview.bytesNeeded, Phase.CANCELLED)
            throw e
        }
        if (unplugged) {
            _progress.value = Progress(done, adds, bytes, preview.bytesNeeded, Phase.UNPLUGGED)
            return Phase.UNPLUGGED
        }
        saveManifest(context, music, preview.manifest, written, preview.steps)
        runCatching { coverTestFolders(context, music, files) }.onFailure { Log.w(TAG, "cover test: ${it.javaClass.simpleName}") }
        _progress.value = Progress(done, adds, bytes, preview.bytesNeeded, Phase.DONE, compressed = preview.compressed, failed = failed)
        return Phase.DONE
    }

    /** Only songs really on the stick go into its manifest (a cancelled run resumes). */
    private fun saveManifest(context: Context, music: DocumentFile, planned: ResonaManifest, written: Map<String, Long>, steps: List<FileStep>) {
        val adds = steps.filterIsInstance<FileStep.Add>().map { it.path }.toSet()
        val songs = planned.songs.filterValues { it.path !in adds || it.path in written }
            .mapValues { (_, song) -> written[song.path]?.let { song.copy(size = it, format = if (song.path.endsWith(".flac")) FLAC_CHECKED else ResonaFileFormat.CURRENT) } ?: song }
        val text = planned.copy(songs = songs).encode()
        val existing = music.findFile(MANIFEST)
        // A sync without changes writes nothing on the stick, not even the manifest.
        if (existing != null) {
            val old = runCatching { context.contentResolver.openInputStream(existing.uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            if (old == text) return
        }
        val file = existing ?: music.createFile("application/json", MANIFEST) ?: return
        runCatching {
            writeSynced(context, file.uri) { it.write(text.toByteArray()); 0L }
        }
    }

    /** [write] again if the first try fails (a loose adapter often only drops out for a moment); 0 if both do. */
    private suspend fun writeTwice(songId: String, write: suspend () -> Long): Long {
        repeat(2) { attempt ->
            try {
                val n = write()
                if (n > 0) return n
                Log.w(TAG, "stick write $songId, try ${attempt + 1}: nothing written")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "stick write $songId, try ${attempt + 1}: ${e.javaClass.simpleName} ${e.message}")
            }
        }
        return 0
    }

    /** As MP3 or M4A, depending on the name in [path]. */
    private suspend fun copyConverted(context: Context, dirs: StickDirs, source: Uri, path: String, tags: Mp4Tags.Tags): Long {
        val work = java.io.File(context.cacheDir, "resona-stick").apply { mkdirs() }
        val original = java.io.File(work, "source")
        val converted = java.io.File(work, "song")
        try {
            context.contentResolver.openInputStream(source)?.use { input -> original.outputStream().use { input.copyTo(it, COPY_BUFFER) } } ?: return 0
            if (path.endsWith(".mp3")) StickFormats.mp3(original, converted, tags) else ResonaAudioConverter.toM4a(original, converted, tags)
            return copyFile(context, dirs, converted, path, mimeOf(path))
        } finally {
            original.delete()
            converted.delete()
        }
    }

    private fun hasSmallBlocks(context: Context, flac: Uri): Boolean =
        runCatching { context.contentResolver.openInputStream(flac)?.use { FlacReblock.hasSmallBlocks(it) } }.getOrNull() == true

    /** A FLAC with small blocks, which the PS5 stops right after the start, with the usual ones. Same sound. */
    private fun copyReblocked(context: Context, dirs: StickDirs, source: Uri, path: String): Long {
        val work = java.io.File(context.cacheDir, "resona-stick").apply { mkdirs() }
        val original = java.io.File(work, "source")
        val converted = java.io.File(work, "song")
        try {
            context.contentResolver.openInputStream(source)?.use { input -> original.outputStream().use { input.copyTo(it, COPY_BUFFER) } } ?: return 0
            val done = runCatching { FlacReblock.convert(original, converted) }.onFailure { Log.w(TAG, "FLAC blocks: ${it.javaClass.simpleName} ${it.message}") }.isSuccess
            return copyFile(context, dirs, if (done) converted else original, path, mimeOf(path))
        } finally {
            original.delete()
            converted.delete()
        }
    }

    private fun copyFile(context: Context, dirs: StickDirs, file: java.io.File, path: String, mime: String): Long =
        writeTo(context, dirs, path, mime) { out -> file.inputStream().use { it.copyTo(out, COPY_BUFFER) } }

    /** New file at [path] (an old one with the name goes first), written by [write] in 1 MB blocks. */
    private fun writeTo(context: Context, dirs: StickDirs, path: String, mime: String, write: (java.io.OutputStream) -> Long): Long {
        val folder = dirs.folder(path.substringBeforeLast('/', ""), create = true) ?: return 0
        val name = path.substringAfterLast('/')
        dirs.delete(path)
        val target = folder.createFile(mime, name) ?: return 0
        if (target.name != name) target.renameTo(name)
        dirs.remember(path, target)
        try {
            val bytes = writeSynced(context, target.uri, write)
            val onStick = target.length()
            if (bytes <= 0 || onStick != bytes) throw java.io.IOException("$onStick of $bytes bytes on the stick")
            return bytes
        } catch (e: Exception) {
            // Half a song would be listed on the PS5 and stop in the middle.
            runCatching { dirs.delete(path) }
            throw e
        }
    }

    /** Really on the stick when this returns, not only in the phone's cache: "done" means it can be unplugged. */
    private fun writeSynced(context: Context, uri: Uri, write: (java.io.OutputStream) -> Long): Long =
        context.contentResolver.openFileDescriptor(uri, "wt")?.use { file ->
            val out = java.io.BufferedOutputStream(java.io.FileOutputStream(file.fileDescriptor), COPY_BUFFER)
            val bytes = write(out)
            out.flush()
            sync(file.fileDescriptor)
            bytes
        } ?: 0

    /** Write errors of the stick often only show up here. Only "this file can't be synced" is no error. */
    private fun sync(file: java.io.FileDescriptor) {
        try {
            Os.fsync(file)
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EINVAL && e.errno != OsConstants.ENOSYS) throw java.io.IOException("sync: ${OsConstants.errnoName(e.errno)}", e)
        }
    }

    private const val COPY_BUFFER = 1024 * 1024

    private fun etaSeconds(startedAt: Long, done: Long, total: Long): Long? = moe.rukamori.archivetune.resona.ResonaEta.remaining(startedAt, done, total)

    /**
     * Cover test (round 12): one song in five variants, to see on the PS5 which
     * one shows a cover. Cover-Test/: a) M4A covr, d) MP3 ID3v2.3 APIC, e) FLAC
     * PICTURE; "Cover-Test b folder.jpg/" and "Cover-Test c cover.jpg/": M4A
     * without an embedded cover plus the folder image. Switched off → only
     * these files are removed.
     */
    private suspend fun coverTestFolders(context: Context, music: DocumentFile, files: ResonaDownloadFiles) {
        val names = mapOf(
            COVER_TEST to listOf("a - M4A mit Cover im Tag (covr).m4a", "d - MP3 mit Cover im Tag (ID3v2.3 APIC).mp3", "e - FLAC mit Cover im Tag (PICTURE).flac"),
            COVER_TEST_B to listOf("b - M4A ohne Cover-Tag, Bild als folder.jpg.m4a", "folder.jpg"),
            COVER_TEST_C to listOf("c - M4A ohne Cover-Tag, Bild als cover.jpg.m4a", "cover.jpg"),
        )
        if (!coverTest(context)) {
            for ((folder, list) in names) {
                val dir = music.findFile(folder) ?: continue
                list.forEach { dir.findFile(it)?.delete() }
                if (dir.listFiles().isEmpty()) dir.delete()
            }
            return
        }
        if (names.all { (folder, list) -> music.findFile(folder)?.let { dir -> list.all { dir.findFile(it) != null } } == true }) return
        val stickManifest = oldManifest(context)
        val songId = playlists(context).asSequence()
            .mapNotNull { stickManifest.playlists[it]?.firstOrNull { id -> files.uriFor(id) != null } }
            .firstOrNull() ?: return
        val source = files.uriFor(songId) ?: return
        val tags = files.tagsFor(songId)
        val cover = tags.cover ?: return
        val coverDirs = StickDirs(music)
        val work = java.io.File(context.cacheDir, "resona-cover-test").apply { mkdirs() }
        try {
            val m4a = java.io.File(work, "source.m4a")
            context.contentResolver.openInputStream(source)?.use { input -> m4a.outputStream().use { input.copyTo(it) } } ?: return
            val a = java.io.File(work, "a.m4a").also { ResonaAudioConverter.toM4a(m4a, it, tags) }
            val plain = java.io.File(work, "plain.m4a").also { StickFormats.m4aWithoutCover(m4a, it, tags) }
            val jpg = java.io.File(work, "cover.jpg").also { it.writeBytes(cover) }
            copyFile(context, coverDirs, a, "$COVER_TEST/${names.getValue(COVER_TEST)[0]}", "audio/mp4")
            if (Mp3Native.available) {
                val d = java.io.File(work, "d.mp3").also { StickFormats.mp3(m4a, it, tags) }
                copyFile(context, coverDirs, d, "$COVER_TEST/${names.getValue(COVER_TEST)[1]}", "audio/mpeg")
            }
            val e = java.io.File(work, "e.flac").also { StickFormats.flac(m4a, it, tags) }
            copyFile(context, coverDirs, e, "$COVER_TEST/${names.getValue(COVER_TEST)[2]}", "audio/flac")
            copyFile(context, coverDirs, plain, "$COVER_TEST_B/${names.getValue(COVER_TEST_B)[0]}", "audio/mp4")
            copyFile(context, coverDirs, jpg, "$COVER_TEST_B/folder.jpg", "image/jpeg")
            copyFile(context, coverDirs, plain, "$COVER_TEST_C/${names.getValue(COVER_TEST_C)[0]}", "audio/mp4")
            copyFile(context, coverDirs, jpg, "$COVER_TEST_C/cover.jpg", "image/jpeg")
            Log.i(TAG, "cover test folders written")
        } finally {
            work.deleteRecursively()
        }
    }

    private fun copy(context: Context, dirs: StickDirs, source: Uri, path: String): Long =
        writeTo(context, dirs, path, mimeOf(path)) { out ->
            context.contentResolver.openInputStream(source)?.use { it.copyTo(out, COPY_BUFFER) } ?: 0L
        }

    private fun mimeOf(path: String): String =
        when (path.substringAfterLast('.').lowercase(java.util.Locale.ROOT)) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            else -> "audio/mp4"
        }

    private fun move(context: Context, dirs: StickDirs, from: String, to: String) {
        val source = dirs.find(from) ?: return
        val sameFolder = from.substringBeforeLast('/', "") == to.substringBeforeLast('/', "")
        if (sameFolder) {
            if (source.renameTo(to.substringAfterLast('/'))) {
                dirs.forget(from)
                dirs.remember(to, source)
            }
            return
        }
        copy(context, dirs, source.uri, to)
        dirs.delete(from)
    }

    fun enqueue(context: Context, allowDrop: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<StickSyncWorker>().setInputData(workDataOf(KEY_ALLOW_DROP to allowDrop)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    /** A USB drive was plugged in: Android takes some seconds to check and mount it. */
    fun onDriveAttached(context: Context) {
        if (volume(context) == null) return
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_ATTACHED, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<StickAttachedWorker>().build())
    }

    fun onDriveDetached(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_ATTACHED)
        dismissAsk(context)
        dismissResult(context)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.resona_stick_title), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    /** "Sync PS5 stick?" when a stick with our folder is mounted. */
    @android.annotation.SuppressLint("MissingPermission")
    fun askToSync(context: Context) {
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val sync =
            PendingIntent.getBroadcast(
                context, 1,
                Intent(context, StickReceiver::class.java).setAction(ACTION_SYNC),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(context.getString(R.string.resona_stick_ask))
                .setContentText(stickName(context).orEmpty())
                .addAction(0, context.getString(R.string.resona_stick_sync_now), sync)
                .setAutoCancel(true)
                .build()
        runCatching { manager.notify(NOTIFY_ASK, notification) }
    }

    /** A drive is plugged in, but the chosen stick is not there: another one, or formatted since (new id). */
    @android.annotation.SuppressLint("MissingPermission")
    fun tellOtherStick(context: Context) {
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val open =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 3, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
        val text = context.getString(R.string.resona_stick_other_text)
        val notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(context.getString(R.string.resona_stick_other))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        runCatching { manager.notify(NOTIFY_ASK, notification) }
    }

    fun dismissAsk(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFY_ASK)

    fun dismissResult(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFY_RESULT)

    /** Mounted volume ("file:///storage/1234-ABCD") is the stick we know. */
    fun isOurStick(context: Context, mounted: Uri?): Boolean {
        val tree = tree(context) ?: return false
        val volume = runCatching { DocumentsContract.getTreeDocumentId(tree).substringBefore(':') }.getOrNull() ?: return false
        return mounted?.path?.trimEnd('/')?.substringAfterLast('/') == volume
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface StickEntryPoint {
    fun database(): MusicDatabase

    fun downloadUtil(): DownloadUtil

    fun downloadFiles(): ResonaDownloadFiles

    fun losslessFiles(): LosslessFiles
}

class StickSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = info(0, 0, 0)

    private fun info(done: Int, total: Int, mb: Long, eta: Long? = null): ForegroundInfo {
        Ps5Stick.ensureChannel(applicationContext)
        val cancel = androidx.work.WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification =
            NotificationCompat.Builder(applicationContext, Ps5Stick.CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(applicationContext.getString(R.string.resona_stick_syncing))
                .setContentText(
                    applicationContext.getString(R.string.resona_stick_progress, done, total, mb) +
                        (eta?.let { " · " + moe.rukamori.archivetune.resona.ResonaEta.text(applicationContext, it) } ?: ""),
                )
                .setProgress(total, done, total == 0)
                .setOngoing(true)
                .setSilent(true)
                .addAction(0, applicationContext.getString(R.string.cancel), cancel)
                .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(Ps5Stick.NOTIFY_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(Ps5Stick.NOTIFY_PROGRESS, notification)
        }
    }

    override suspend fun doWork(): Result {
        Ps5Stick.dismissAsk(applicationContext)
        runCatching { setForeground(info(0, 0, 0)) }
        val phase =
            Ps5Stick.run(applicationContext, inputData.getBoolean(Ps5Stick.KEY_ALLOW_DROP, false)) { p ->
                runCatching { setForegroundAsync(info(p.done, p.total, p.bytes / (1024 * 1024), p.etaSeconds)) }
            }
        notifyResult(phase)
        return if (phase == Ps5Stick.Phase.DONE) Result.success() else Result.failure()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun notifyResult(phase: Ps5Stick.Phase) {
        val failed = Ps5Stick.progress.value?.failed ?: 0
        val message =
            when (phase) {
                Ps5Stick.Phase.DONE -> R.string.resona_stick_done
                Ps5Stick.Phase.NO_SPACE -> R.string.resona_stick_no_space
                Ps5Stick.Phase.UNPLUGGED -> R.string.resona_stick_unplugged
                else -> R.string.resona_stick_failed
            }
        val text =
            if (phase == Ps5Stick.Phase.DONE && failed > 0) {
                applicationContext.getString(R.string.resona_stick_songs_failed, failed)
            } else {
                applicationContext.getString(message)
            }
        val notification =
            NotificationCompat.Builder(applicationContext, Ps5Stick.CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(applicationContext.getString(R.string.resona_stick_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .apply {
                    if (phase == Ps5Stick.Phase.DONE) {
                        val eject =
                            PendingIntent.getActivity(
                                applicationContext, 2, Ps5Stick.ejectIntent(applicationContext),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            )
                        setContentIntent(eject)
                        addAction(0, applicationContext.getString(R.string.resona_stick_eject), eject)
                    }
                }
                .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(Ps5Stick.NOTIFY_RESULT, notification) }
    }
}

/** Waits until the plugged-in drive is mounted, then asks to sync if it is the chosen stick. */
class StickAttachedWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        repeat(MOUNT_WAIT_SECONDS) {
            if (Ps5Stick.isPluggedIn(applicationContext)) {
                Ps5Stick.askToSync(applicationContext)
                return Result.success()
            }
            delay(1_000)
        }
        Ps5Stick.tellOtherStick(applicationContext)
        return Result.success()
    }

    private companion object {
        const val MOUNT_WAIT_SECONDS = 30
    }
}

/** Stick mounted → ask; "Sync now" from the notification → worker. */
class StickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MEDIA_MOUNTED -> if (Ps5Stick.isOurStick(context, intent.data)) Ps5Stick.askToSync(context)
            Intent.ACTION_MEDIA_UNMOUNTED ->
                if (Ps5Stick.isOurStick(context, intent.data)) {
                    Ps5Stick.dismissAsk(context)
                    Ps5Stick.dismissResult(context)
                }
            // Android announces MEDIA_MOUNTED only for volumes apps may see, not for sticks on an adapter.
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> if (isDrive(intent)) Ps5Stick.onDriveAttached(context)
            UsbManager.ACTION_USB_DEVICE_DETACHED -> if (isDrive(intent)) Ps5Stick.onDriveDetached(context)
            Ps5Stick.ACTION_SYNC -> Ps5Stick.enqueue(context)
        }
    }

    private fun isDrive(intent: Intent): Boolean {
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return false
        return (0 until device.interfaceCount).any { device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
    }
}
