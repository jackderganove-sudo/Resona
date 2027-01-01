/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsearch

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.resona.extras.LyricsSearchKey
import moe.rukamori.archivetune.utils.dataStore
import javax.inject.Inject

data class LyricsSearchItem(
    val song: Song,
    val hit: LyricsHit,
)

data class LyricsSearchState(
    val query: String = "",
    val items: List<LyricsSearchItem> = emptyList(),
    /** Lyrics are still being read, more may be found. */
    val reading: Boolean = false,
)

/** "In lyrics" of the library search. Without a query nothing is read. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LyricsSearchViewModel
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val database: MusicDatabase,
        private val library: LyricsLibrary,
    ) : ViewModel() {
        /** Empty while nothing should be searched in lyrics. */
        val query = MutableStateFlow("")

        private val enabled = context.dataStore.data.map { it[LyricsSearchKey] ?: true }.distinctUntilChanged()

        val loading = library.loading

        val state =
            combine(query, enabled) { query, enabled -> if (enabled) query.trim() else "" }
                .distinctUntilChanged()
                .flatMapLatest { query ->
                    channelFlow {
                        if (query.isEmpty()) {
                            send(LyricsSearchState())
                            return@channelFlow
                        }
                        // Not for every letter.
                        delay(TYPING_MS)
                        send(LyricsSearchState(query, find(query), reading = true))
                        library.refresh { complete -> send(LyricsSearchState(query, find(query), reading = !complete)) }
                    }
                }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LyricsSearchState())

        /** Songs without stored lyrics; counted again after loading. */
        val missing =
            library.loading
                .map { it?.state }
                .distinctUntilChanged()
                .flatMapLatest { flow { emit(library.missingCount()) } }
                .flowOn(Dispatchers.IO)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

        fun loadMissing() = library.loadMissing()

        fun stopLoading() = library.stopLoading()

        private suspend fun find(query: String): List<LyricsSearchItem> {
            val hits = library.search(query)
            if (hits.isEmpty()) return emptyList()
            val songs = database.getSongsByIds(hits.map { it.songId }).associateBy { it.id }
            return hits.mapNotNull { hit ->
                songs[hit.songId]
                    ?.takeIf { song -> song.artists.none { it.blockedAt != null } }
                    ?.let { LyricsSearchItem(it, hit) }
            }
        }

        private companion object {
            const val TYPING_MS = 250L
        }
    }
