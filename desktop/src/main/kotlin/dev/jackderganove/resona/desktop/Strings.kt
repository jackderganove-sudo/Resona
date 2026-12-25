package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.system.Platform
import moe.rukamori.archivetune.history.HistoryMixes
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * UI texts, German or English after the system language. Mix texts are the same as on
 * Android (resona_history_mix_*) and iPad.
 */
class Strings(val locale: Locale = Locale.getDefault()) {
    val de: Boolean = locale.language == "de"

    fun t(de: String, en: String) = if (this.de) de else en

    val home get() = t("Start", "Home")
    val search get() = t("Suche", "Search")
    val library get() = t("Bibliothek", "Library")
    val history get() = t("Verlauf", "History")
    val queue get() = t("Warteschlange", "Queue")
    val searchHint get() = t("Songs suchen", "Search songs")
    val searchFailed get() = t("Suche fehlgeschlagen. Internetverbindung prüfen.", "Search failed. Check your connection.")
    val noResults get() = t("Keine Treffer", "No results")
    val play get() = t("Abspielen", "Play")
    val shuffle get() = t("Zufällig", "Shuffle")
    val radio get() = t("Radio starten", "Start radio")
    val playNext get() = t("Als Nächstes", "Play next")
    val enqueue get() = t("Zur Warteschlange", "Add to queue")
    val remove get() = t("Entfernen", "Remove")
    val like get() = t("Gefällt mir", "Like")
    val liked get() = t("Lieblingssongs", "Liked songs")
    val playlists get() = t("Playlists", "Playlists")
    val deletePlaylist get() = t("Playlist löschen", "Delete playlist")
    val emptyLibrary get() = t("Noch nichts gespeichert. Songs mit dem Herz markieren oder einen Mix als Playlist speichern.", "Nothing saved yet. Like songs or save a mix as a playlist.")
    val emptyHistory get() = t("Noch kein Verlauf. Was du hier hörst, erscheint hier.", "No history yet. What you play shows up here.")
    val emptyQueue get() = t("Die Warteschlange ist leer.", "The queue is empty.")
    val nothingPlaying get() = t("Nichts läuft", "Nothing playing")
    val forYou get() = t("Für dich aus deinem Verlauf", "For you from your history")
    val forYouHint get() = t("Die Mixe erscheinen, sobald genug Verlauf da ist (50 Wiedergaben über mindestens 7 Tage).", "Mixes appear once there is enough history (50 plays over at least 7 days).")
    val recentlyPlayed get() = t("Zuletzt gehört", "Recently played")
    val skippedMark get() = t("übersprungen", "skipped")
    val historyOff get() = t("Verlauf pausieren", "Pause history")
    val historyOn get() = t("Verlauf aufzeichnen", "Record history")
    val mpvMissing get() = if (Platform.isMac) t("libmpv konnte nicht geladen werden. Bitte Resona neu installieren.", "Could not load libmpv. Please reinstall Resona.") else t("libmpv nicht gefunden. Bitte mpv und yt-dlp installieren (z. B. „sudo pacman -S mpv yt-dlp“).", "libmpv not found. Please install mpv and yt-dlp (e.g. \"sudo pacman -S mpv yt-dlp\").")
    val loadFailed get() = if (Platform.isMac) t("Song konnte nicht geladen werden (neueste Resona-Version?).", "Could not load the song (is Resona up to date?).") else t("Song konnte nicht geladen werden (yt-dlp aktuell?).", "Could not load the song (is yt-dlp up to date?).")
    val radioFailed get() = t("Radio konnte nicht geladen werden.", "Could not load the radio.")
    val saveAsPlaylist get() = t("Als Playlist speichern", "Save as playlist")
    fun saved(name: String) = t("Playlist „$name“ gespeichert", "Saved playlist \"$name\"")
    fun songs(n: Int) = if (de) (if (n == 1) "1 Song" else "$n Songs") else (if (n == 1) "1 song" else "$n songs")
    val clear get() = t("Leeren", "Clear")
    val settings get() = t("Einstellungen", "Settings")
    val miniPlayer get() = t("Mini-Player", "Mini player")
    val showWindow get() = t("Resona anzeigen", "Show Resona")
    val quit get() = t("Beenden", "Quit")
    val playPause get() = t("Wiedergabe/Pause", "Play/Pause")
    val next get() = t("Nächster Titel", "Next track")
    val previous get() = t("Vorheriger Titel", "Previous track")
    val closeToTray get() = t("Beim Schließen im Tray weiterspielen", "Keep playing in the tray when closed")
    val closeToTrayHint get() = t("Das Fenster verschwindet, die Musik läuft weiter. Über das Tray-Symbol oder die Mediensteuerung kommst du zurück.", "The window hides and the music keeps playing. Get it back from the tray icon or the media controls.")
    val noTray get() = t("Diese Desktop-Umgebung bietet kein Tray an.", "This desktop has no system tray.")
    val miniOnTop get() = t("Mini-Player immer im Vordergrund", "Mini player always on top")
    val recordHistory get() = t("Verlauf aufzeichnen", "Record listening history")
    val recordHistoryHint get() = t("Wiedergaben ab 30 s landen im Verlauf und in den Mixen. Kürzere zählen als übersprungen.", "Plays of 30 s or more go into the history and the mixes; shorter ones count as skipped.")
    val mediaKeys get() = if (Platform.isMac) t("Medientasten und Kontrollzentrum sind aktiv.", "Media keys and Control Centre are active.") else t("Medientasten und Mediensteuerung (MPRIS) sind aktiv.", "Media keys and media controls (MPRIS) are active.")
    val mediaKeysOff get() = if (Platform.isMac) t("Medientasten sind aus.", "Media keys are off.") else t("Keine Sitzungs-D-Bus gefunden: Medientasten sind aus.", "No session D-Bus found: media keys are off.")
    fun version(v: String) = t("Version $v", "Version $v")
    val syncTitle get() = t("Geräte im Heimnetz", "Devices on your home network")
    val syncOff get() = t("Der Abgleich ist ausgeschaltet.", "Sync is off.")
    fun syncRunning(host: String, port: Int) = t("Jedes Gerät gleicht mit jedem ab: Likes, eigene Playlists und Verlauf zwischen diesem Rechner, Handy und iPad. Dieser Rechner ist erreichbar unter $host:$port.", "Every device syncs with every other: likes, your playlists and history between this computer, phone and iPad. This computer is reachable at $host:$port.")
    fun syncNotRunning(err: String) = t("Abgleich konnte nicht starten: $err", "Sync could not start: $err")
    val syncPair get() = t("Gerät koppeln", "Pair a device")
    val syncPairHint get() = t("Auf dem anderen Gerät: QR-Code mit der Kamera scannen (öffnet Resona) oder in Resona › Einstellungen › Heimnetz-Sync › Mit Gerät koppeln Adresse und Code eintippen.", "On the other device: scan the QR code with the camera (opens Resona) or type address and code in Resona › Settings › Home network sync › Pair with a device.")
    fun syncAddress(host: String, port: Int) = t("Adresse: $host:$port", "Address: $host:$port")
    fun syncExpires(seconds: Long) = t("Gültig noch ${seconds / 60}:${"%02d".format(seconds % 60)} Min.", "Valid for ${seconds / 60}:${"%02d".format(seconds % 60)} min")
    val syncPairWith get() = t("Mit Gerät koppeln", "Pair with a device")
    val syncPairWithHint get() = t("Auf dem anderen Gerät „Dieses Gerät koppeln“ wählen, dann hier den Link oder Adresse und Code eingeben.", "Choose “Pair this device” on the other device, then enter the link or address and code here.")
    val syncLinkLabel get() = t("Link oder Adresse (z. B. 192.168.1.20:47321)", "Link or address (e.g. 192.168.1.20:47321)")
    val syncCodeLabel get() = t("Kopplungscode", "Pairing code")
    val syncConnect get() = t("Koppeln", "Pair")
    val syncNow get() = t("Jetzt abgleichen", "Sync now")
    val syncBusy get() = t("Gleiche ab…", "Syncing…")
    val syncUnreachable get() = t("nicht erreichbar (App dort öffnen)", "not reachable (open the app there)")
    fun syncProblem(p: dev.jackderganove.resona.desktop.sync.SyncHub.Problem) =
        when (p) {
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.UNREACHABLE -> t("Das Gerät ist nicht erreichbar. Ist Resona dort geöffnet und im selben Netz?", "The device is not reachable. Is Resona open there and on the same network?")
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.BAD_KEY -> t("Der Code ist falsch oder abgelaufen.", "The code is wrong or expired.")
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.REJECTED -> t("Das Gerät hat die Anfrage abgelehnt.", "The device rejected the request.")
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.PROTOCOL -> t("Die Antwort war nicht lesbar. Aktualisiere Resona auf beiden Geräten.", "The answer could not be read. Update Resona on both devices.")
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.INPUT -> t("Gib den Link ein oder Adresse und den 12-stelligen Code.", "Enter the link, or the address and the 12-character code.")
            dev.jackderganove.resona.desktop.sync.SyncHub.Problem.OTHER -> t("Abgleich fehlgeschlagen.", "Sync failed.")
        }
    val syncPeers get() = t("Gekoppelte Geräte", "Paired devices")
    fun syncLast(time: String) = t("Zuletzt abgeglichen: $time", "Last synced: $time")
    val syncSwitch get() = t("Heimnetz-Sync", "Home network sync")
    val syncSwitchHint get() = t("Aus: kein offener Port, keine Anzeige im Netz, kein automatischer Abgleich.", "Off: no open port, not announced on the network, no automatic sync.")
    fun syncLastAny(time: String) = t("Zuletzt synchronisiert: $time", "Last synced: $time")
    val syncLogTitle get() = t("Protokoll", "Log")
    val syncLogEmpty get() = t("Noch keine Einträge.", "No entries yet.")
    val syncLogClear get() = t("Protokoll leeren", "Clear log")
    fun syncLogSync(sent: Int, received: Int) = t("Abgeglichen: $sent gesendet, $received empfangen", "Synced: $sent sent, $received received")
    fun syncLogServed(received: Int) = t("Von dort abgeglichen: $received empfangen", "Synced from there: $received received")
    val syncLogPaired get() = t("Gekoppelt", "Paired")
    val syncLogRemoved get() = t("Gerät entfernt", "Device removed")
    fun confirmDeletePlaylist(name: String) = t("Playlist „$name“ löschen? Sie verschwindet auch auf den gekoppelten Geräten.", "Delete playlist “$name”? It also disappears on paired devices.")
    fun confirmRemoveDevice(name: String) = t("„$name“ entfernen? Danach muss das Gerät neu gekoppelt werden.", "Remove “$name”? The device has to be paired again afterwards.")
    fun syncLogError(kind: String) =
        when (kind) {
            "UNREACHABLE" -> t("Nicht erreichbar", "Not reachable")
            "BAD_KEY", "REJECTED" -> t("Abgelehnt (Gerät neu koppeln)", "Rejected (pair the device again)")
            else -> t("Fehlgeschlagen", "Failed")
        }
    fun syncLogConflict(kind: String, resolution: String, name: String) =
        when {
            kind == "playlist" && resolution == "kept" -> t("Konflikt „$name“: auf einem Gerät gelöscht, auf dem anderen geändert – Playlist bleibt erhalten", "Conflict “$name”: deleted on one device, changed on the other – playlist kept")
            kind == "playlist" -> t("Konflikt „$name“: auf beiden Geräten geändert – zusammengeführt, alle Songs bleiben", "Conflict “$name”: changed on both devices – merged, all songs kept")
            resolution == "liked" -> t("Konflikt bei „$name“: Like und Entfernen gleichzeitig – neuere Änderung (Like) gilt", "Conflict for “$name”: liked and unliked at once – newer change (like) wins")
            else -> t("Konflikt bei „$name“: Like und Entfernen gleichzeitig – neuere Änderung (entfernt) gilt", "Conflict for “$name”: liked and unliked at once – newer change (unlike) wins")
        }
    val syncNever get() = t("Noch nicht abgeglichen", "Not synced yet")
    val cancel get() = t("Abbrechen", "Cancel")
    val shortcuts get() = t("Tastenkürzel: Strg+Leertaste Wiedergabe/Pause, Strg+→/← nächster/vorheriger Titel, Strg+F Suche", "Shortcuts: Ctrl+Space play/pause, Ctrl+→/← next/previous, Ctrl+F search")
    val about get() = t("Über Resona", "About Resona")

    // ---- history mixes (identical to Android HistoryMixTexts) ----

    fun mixTitle(mix: HistoryMixes.Mix): String =
        when (mix.kind) {
            HistoryMixes.Kind.ONE_YEAR_AGO -> t("Vor einem Jahr", "One year ago")
            HistoryMixes.Kind.THIS_TIME -> t("Um diese Uhrzeit", "At this time")
            HistoryMixes.Kind.UNDERRATED -> t("Unterschätzt", "Underrated")
            HistoryMixes.Kind.LONG_TIME -> t("Lange nicht gehört", "Long time no hear")
            HistoryMixes.Kind.ON_REPEAT -> t("Deine Dauerbrenner", "On repeat")
            HistoryMixes.Kind.DISCOVERED -> t("Entdeckt im ${monthName(mix)}", "Discovered in ${monthName(mix)}")
        }

    fun mixSubtitle(mix: HistoryMixes.Mix): String =
        when (mix.kind) {
            HistoryMixes.Kind.ONE_YEAR_AGO -> {
                val d = mix.date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)).orEmpty()
                t("Rund um den $d", "Around $d")
            }
            HistoryMixes.Kind.THIS_TIME -> {
                val day = mix.weekday?.getDisplayName(TextStyle.FULL, locale).orEmpty()
                t("Typisch für ${dayPart(mix.dayPart, day)}", "Typical for ${dayPart(mix.dayPart, day)}")
            }
            HistoryMixes.Kind.UNDERRATED -> t("Komplett gehört, selten gespielt", "Heard in full, rarely played")
            HistoryMixes.Kind.LONG_TIME -> t("Frühere Favoriten, seit über 2 Monaten nicht gelaufen", "Former favourites, not played for over 2 months")
            HistoryMixes.Kind.ON_REPEAT -> t("Deine Top-Songs der letzten 30 Tage", "Your top songs of the last 30 days")
            HistoryMixes.Kind.DISCOVERED -> t("In diesem Monat zum ersten Mal gehört", "First heard that month")
        }

    fun dayPart(part: HistoryMixes.DayPart?, day: String): String =
        when (part) {
            HistoryMixes.DayPart.MORNING -> t("${day}morgen", "$day morning")
            HistoryMixes.DayPart.MIDDAY -> t("${day}mittag", "$day midday")
            HistoryMixes.DayPart.AFTERNOON -> t("${day}nachmittag", "$day afternoon")
            HistoryMixes.DayPart.EVENING -> t("${day}abend", "$day evening")
            else -> t("${day}nacht", "$day night")
        }

    /** "Vor einem Jahr · 14.12.2026" */
    fun mixPlaylistName(mix: HistoryMixes.Mix, today: LocalDate): String =
        mixTitle(mix) + " · " + today.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

    private fun monthName(mix: HistoryMixes.Mix): String {
        val month = mix.month ?: return ""
        val name = month.month.getDisplayName(TextStyle.FULL, locale)
        return if (month.year == LocalDate.now().year) name else "$name ${month.year}"
    }

    fun error(e: dev.jackderganove.resona.desktop.player.PlayerController.PlayerError): String =
        when (e) {
            dev.jackderganove.resona.desktop.player.PlayerController.PlayerError.MPV_MISSING -> mpvMissing
            dev.jackderganove.resona.desktop.player.PlayerController.PlayerError.LOAD_FAILED -> loadFailed
            dev.jackderganove.resona.desktop.player.PlayerController.PlayerError.RADIO_FAILED -> radioFailed
            dev.jackderganove.resona.desktop.player.PlayerController.PlayerError.SOURCE_FAILED -> t("Stream der Quelle nicht abrufbar.", "Could not get the stream from the source.")
        }
}
