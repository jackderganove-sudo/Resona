# Runde 19 – Resona Desktop für Linux und Heimnetz-Sync

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde19.md`,
`Resona-Android/docs/progress-runde19.md`). Grundlage: Plan am Ende von progress-runde18.md.

| Punkt | Inhalt | Release |
|---|---|---|
| 1 | Desktop-Grundgerüst: Modul `:desktop` (Compose Multiplatform), Wiedergabe über libmpv + yt-dlp, Suche, Warteschlange, Radio, Verlauf + Verlauf-Mixe, Bibliothek; Linux-Build in CI (deb, rpm, tar.gz) | Desktop v0.1.0 (+ Android v1.0.30 ohne App-Änderung) |
| 2 | MPRIS (Medientasten, GNOME/KDE-Mediensteuerung, playerctl), eine Instanz (zweiter Start übergibt Link/Datei), Tray, Mini-Player, Einstellungen | Desktop v0.1.1 (+ Android v1.0.31 ohne App-Änderung) |
| 3 | Heimnetz-Sync, jedes Gerät mit jedem: Modul `:sync`, Desktop und Android (Einstellungen › Verhalten › Heimnetz-Sync) | Desktop v0.1.2, Android v1.0.32 |
| 4 | Heimnetz-Sync auf dem iPad (Einstellungen › Inhalte › Heimnetz-Sync) | iPad v0.8.41 |

## Entscheidungen

- Desktop im Android-Repo (Compose Multiplatform), damit `:core` (YouTube Music), `:history`
  (Verlaufsregeln, Mixe) und `:sync` geteilt werden. Nur Linux (x86_64).
- Wiedergabe: libmpv über JNA, YouTube über mpv-ytdl-Hook (yt-dlp). Vorausgesetzt werden
  libmpv (Paket `mpv` bzw. `libmpv2`) und `yt-dlp` (in den Paketen nicht als Abhängigkeit
  eingetragen); fehlt libmpv, zeigt die App einen Hinweis statt abzustürzen.
- Releases des Desktops heißen `desktop-v0.x.y` und werden mit `--latest=false` angelegt: Der
  Android-Updater nimmt weiter nur `v1.x`-Tags.
- Sync-Aufbau: jedes Gerät mit jedem (Emils Wahl, 14.12.). Jedes Gerät ist Server und Client
  (`SyncNode` / `HSNode`); Handy und iPad antworten nur, solange Resona offen ist, der Desktop
  immer. Wiedergaben, die ein Gerät von einem anderen bekommen hat, gibt es beim nächsten
  Abgleich weiter, so kommen sie auch über Umwege überall an.

## Punkt 1 + 2: Desktop

- Daten unter XDG-Pfaden: `~/.local/share/resona/resona.db` (SQLite), Einstellungen in
  `~/.config/resona/`. Verlauf mit denselben Regeln wie die Apps (`ListenRules`:
  ab 30 s Verlauf, darunter `listen_skip`, „übersprungen“ vor der Hälfte).
- Tastatur: Strg+F Suche, Strg+Leertaste Play/Pause, Strg+←/→ vorheriger/nächster Titel.
- MPRIS-Busname `org.mpris.MediaPlayer2.resona`; derselbe Name sorgt für „nur eine
  Instanz“ (zweiter Start ruft `OpenUri` der laufenden Instanz auf und beendet sich).
- CI (`desktop.yml`): Tests (`:desktop`, `:history`, `:sync`), Pakete, Startcheck unter Xvfb
  (spielt einen erzeugten Ton, prüft über MPRIS Playing/Paused, zweite Instanz, Quit und
  genau einen Verlaufseintrag).

## Punkt 3 + 4: Heimnetz-Sync

Protokoll 1 (Kotlin `:sync`, Swift `Trop/Resona/Sync`, gleiche Testvektoren):

- HTTP auf Port 47321, mDNS `_resona-sync._tcp` (TXT `id`, `name`, `v`).
- Kopplung: Ein Gerät zeigt „Dieses Gerät koppeln“ mit QR-Code
  `resona-sync://pair?h=&p=&d=&n=&c=` und Code (12 Zeichen Crockford-Base32, 10 Minuten
  gültig, nach einer Kopplung verbraucht), das andere scannt ihn mit der Kamera (öffnet
  Resona) oder tippt Adresse + Code ein; die Geräte-ID kommt dann von `/v1/info`
  (öffentlich, nur Name/ID). Danach kennen sich beide (Adresse aus der Verbindung, Port aus
  der Geräteinfo) und können sich gegenseitig anrufen.
- Schlüssel = PBKDF2-HMAC-SHA256(Code, „resona-sync/v1/“ + ID des Code-Geräts, 100 000 Runden,
  32 Byte). Jede Anfrage/Antwort ist AES-256-GCM-verschlüsselt (Zusatzdaten: Gerät, Zeit,
  Pfad), ±10 Minuten Uhrabweichung, Nonces werden nicht zweimal angenommen.
- Kein TLS nötig; Android und iPad sprechen HTTP über eine einfache TCP-Verbindung
  (Android blockiert Klartext-HttpURLConnection, iOS ATS greift bei NWConnection nicht).
- Abgeglichen werden: Wiedergaben und Skips (Vereinigung über eine eindeutige ID aus
  Song, Zeit in ms und Hördauer, nie doppelt), Likes und eigene Playlists (letzte Änderung
  gewinnt; bei Gleichstand gewinnt „geliked“ bzw. der größere Name). YouTube-Playlists
  und importierte Wiedergaben (Runde 18) werden nicht abgeglichen.
- Änderungen an Likes/Playlists erkennt jede Plattform durch Vergleich mit dem zuletzt
  abgeglichenen Stand (Tabellen `sync_like`/`sync_playlist` bzw. `resona_sync_*`), ohne
  Eingriffe in bestehende Like-/Playlist-Funktionen.
- Likes, die von einem anderen Gerät kommen, gehen auf Android und iPad zusätzlich an
  YouTube (wenn angemeldet), sonst würde der YouTube-Likes-Abgleich sie wieder entfernen.
- Cursor je Gegenstelle und Richtung (`theirCursor`, `myCursor`).
- Abgleich beim App-Start bzw. Aktivwerden (höchstens alle 15 Minuten), Desktop zusätzlich
  alle 15 Minuten, und per Knopf. Nicht erreichbare Geräte werden in der Liste markiert.
- iPad-Typen heißen `HS…` (z. B. `HSSong`), weil `SyncSong`/`SyncPlaylist` schon zur
  YouTube-Bibliothekssynchronisation gehören.
- Logs enthalten nur Anzahlen, keine Titel.

## Tests

- `:sync:test` (Schlüssel-, ID-, Umschlag- und JSON-Vektoren, Zusammenführen, `SyncMeshTest`:
  drei Geräte über echte Sockets ohne Zentrale), `SyncHubTest` (Handy ↔ Desktop und
  Desktop ↔ Desktop per Adresse + Code, falscher Code, Rückruf), Android `HomeSyncTest` (Eingabe, Zeitumrechnung Room ↔ Epoch),
  iPad `HomeSyncTests` (gleiche Vektoren, GRDB-Store zwischen zwei Datenbanken, zwei iPads
  über Loopback).
- Alle SQL-Abfragen des Android-Stores gegen das Room-Schema 42 geprüft.

## Offen

- Gerätetest Pixel ↔ Desktop (auf Emils PC), iPad ↔ Desktop und Pixel ↔ iPad.
- Handy/iPad finden eine geänderte Adresse der Gegenstelle erst, wenn diese sich meldet
  (mDNS-Suche auf Handy/iPad noch nicht eingebaut; der Desktop meldet sich per mDNS an).
- Desktop nur x86_64; Flatpak/AppImage später.
