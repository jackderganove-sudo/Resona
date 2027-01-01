/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import androidx.datastore.preferences.core.booleanPreferencesKey

/** Every small extra has its own switch in Einstellungen > Extras (Emil's rule); all but the bass vibration start switched on. */

/** "Already in: …" in the dialog that adds a song to a playlist. */
val AlreadyInKey = booleanPreferencesKey("resona_already_in")

/** "You and this artist" on the artist page. */
val ArtistStoryKey = booleanPreferencesKey("resona_artist_story")

/** Shaking the phone picks other next songs. */
val ShakeForNewSongsKey = booleanPreferencesKey("resona_shake_new_songs")

/** The tapped cover glides from the list into the page it opens, and back. */
val FlyingCoversKey = booleanPreferencesKey("resona_flying_covers")

/** The bass as a fine vibration; off at first, because a vibrating phone would surprise. */
val BassVibrationKey = booleanPreferencesKey("resona_bass_vibration")

/** "Share as video" for a piece of the lyrics. */
val LyricsVideoKey = booleanPreferencesKey("resona_lyrics_video")

/** NFC stickers that start a playlist: writing them and reacting to them. */
val NfcPlaylistsKey = booleanPreferencesKey("resona_nfc_playlists")

/** "My devices": lyrics delay, buttons and autostart per headphone or speaker. */
val DeviceProfilesKey = booleanPreferencesKey("resona_devices_enabled")

/** New releases of the user's artists: page, home section and the check in the background. */
val ReleaseRadarKey = booleanPreferencesKey("resona_release_radar")

/** The notification of the release radar. */
val ReleaseRadarNotifyKey = booleanPreferencesKey("resona_release_radar_notify")

/** Party guests request songs in their browser. Only this switch is in Extras, the rest is on the party page. */
val PartyRequestsKey = booleanPreferencesKey("resona_party_requests")

/** Finds songs of the library by a scrap of their lyrics. */
val LyricsSearchKey = booleanPreferencesKey("resona_lyrics_search")

/** Long mixes and podcasts go on where they were stopped. */
val ResumeLongKey = booleanPreferencesKey("resona_resume_long")

/** "Sound path" in the player menu. */
val SoundPathKey = booleanPreferencesKey("resona_sound_path")

/** Sing mode in karaoke: notes, own voice and points. */
val SingModeKey = booleanPreferencesKey("resona_sing_mode")

/** The map of similar artists: entry in the main menu and on the artist page. */
val ArtistMapKey = booleanPreferencesKey("resona_artist_map")

/** Family tree of a song: who wrote, produced, sampled and covered it. */
val SongTreeKey = booleanPreferencesKey("resona_song_tree")
