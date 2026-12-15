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

## Abschluss (14.12., Nachmittag)

Emils Auftrag „Runde 19 abschließen“, während Pixel und iPad nicht im Heimnetz waren.

### 1. Pakete für CachyOS

- Arch-Paket `resona-desktop-bin` (PKGBUILD + `.pkg.tar.zst`, gebaut mit `makepkg` in einem
  Arch-Container) und AppImage, beide in der CI und im Release neben `.deb`/`.rpm`/`.tar.gz`,
  außerdem am neuesten Android-Release neben der APK.
- `.desktop`-Eintrag (Fensterklasse `resona`, MPRIS-Aktionen), Icons 16–512 px aus dem
  App-Icon-Satz; das in Resona gewählte App-Icon wird ins Benutzer-Icon-Theme geschrieben.
- HiDPI: Einstellung, sonst `RESONA_SCALE`/`GDK_SCALE`/`QT_SCALE_FACTOR`, unter Hyprland die
  Monitor-Skalierung (bei `xwayland:force_zero_scaling`). Wayland nativ geht mit Compose
  Desktop noch nicht (Skiko kennt nur X11), Resona läuft über XWayland – Grund in
  `angleichung.md`.
- Update-Hinweis aus den GitHub-Releases (`desktop-v*`), nie erzwungen, abschaltbar.
- Installationsanleitung: `docs/desktop.md`.

### 2. Desktop auf iPad/Android-Stand

Gemeinsamer Code: alle reinen JVM-Module (`:sources`, alle `:lyrics:*`, `:history`, `:sync`)
und reine Dateien aus `app/` (AutoEq, Wort-Schätzung, Lyrics-Tempo, CTC-Aligner, Dateiplan,
MP4-Tags, Most Replayed). Umgesetzt: Lyrics aller 14 Anbieter mit Wort-Sync, Animationen
(Füllen/Glow/Bounce/Wave), Tiefen-Blur, Übersetzung, Editor, Selbst-Sync, KI-Sync (CTC über
ONNX Runtime, Fallback whisper.cpp); Player mit Farbverlauf, Puls, Crossfade (zwei mpv-Decks),
Tempo/Tonhöhe, Schlaf-Timer, Zum-Drop, Warteschlangen-Extras; Glas-Look und
Caelestia/Matugen-Farben; Mixcloud/SoundCloud; PipeWire-Ausgabe, EQ pro Gerät, AutoEq;
Downloads nach `~/Music/Resona`, PS5-Stick, Verlauf-Import; Mini-Lyrics-Fenster;
Tastenkürzel. Lücken mit Grund: Desktop-Spalte in `angleichung.md`.

### 3. Heimnetz-Sync

Neu in allen drei Apps:
- Gleichzeitige Änderungen werden zusammengeführt statt überschrieben: Hat seit dem letzten
  Abgleich jedes Gerät dieselbe Playlist geändert, bleiben die Songs beider Versionen;
  gelöscht gegen geändert behält die Playlist. Likes bleiben „neuere Änderung gilt“, der
  Konflikt wird auf dem Gerät protokolliert, dessen Änderung unterlag.
- Nur Heimnetz: Anfragen von öffentlichen Adressen werden abgelehnt (privat, Link-Local,
  Loopback, IPv6-ULA erlaubt), Ziele beim Koppeln/Abgleichen ebenso geprüft.
- Schalter „Heimnetz-Sync“: aus = kein offener Port, kein mDNS, kein automatischer Abgleich.
  Neue Installationen starten aus, mit gekoppelten Geräten bleibt er an. Koppeln schaltet ihn ein.
- „Zuletzt synchronisiert“ und Protokoll (Abgleiche, Fehler, Konflikte; Song-/Playlist-Namen
  nur lokal in der App, nicht in Logs).
- Desktop: Songs zu Playlists hinzufügen/entfernen (vorher nur Mixe speichern/löschen).

| Fall | Test | Ergebnis |
|---|---|---|
| Koppeln per Code, falscher Code abgelehnt | `SyncMeshTest`, `SyncHubTest`, `SyncTwoDesktopsTest` | grün |
| Code nur 10 Min. gültig und nur einmal | `SyncConflictTest.pairingCodeIsShortLivedAndSingleUse` | grün |
| Like, neue Playlist, Verlauf erscheinen auf dem anderen Gerät | `SyncTwoDesktopsTest` (zwei Desktop-Instanzen über HTTP), `SyncMeshTest` (drei Knoten) | grün |
| Konflikt: beide ändern dieselbe Playlist → zusammengeführt, nichts verloren | `SyncConflictTest`, `SyncTwoDesktopsTest`, Vektoren Kotlin = Swift | grün |
| Löschen wird übertragen; Löschen gegen Ändern behält die Playlist | `SyncConflictTest`, `SyncTwoDesktopsTest`, Vektoren | grün |
| Like-Konflikt protokolliert, neuere Änderung gilt | `SyncConflictTest`, Vektoren | grün |
| Gerät offline, später wieder da → holt nach | `SyncConflictTest.offlineDeviceCatchesUpLater`, `SyncTwoDesktopsTest` | grün |
| Gerät entfernen → wird abgelehnt, neu koppeln geht | `SyncConflictTest`, `SyncTwoDesktopsTest` | grün |
| Nur Heimnetz (öffentliche Adressen 403) | `SyncConflictTest.onlyHomeNetworkAndNoPortWhenOff`, iPad `testHomeNetworkOnly` | grün |
| Sync aus → Port geschlossen | `SyncConflictTest`, `SyncTwoDesktopsTest` | grün |
| Verschlüsselung (AES-GCM, Replay, Zeitfenster) | `SyncProtocolTest`, iPad `HomeSyncTests` | grün |
| Echte Geräte Pixel ↔ Desktop ↔ iPad | Checkliste unten | offen (mit Emil) |

Ein Android-Emulator lief in dieser Cloud-Sitzung nicht; die zweite Desktop-Instanz ersetzt
ihn, Android nutzt denselben `:sync`-Kern.

### Geräte-Checkliste (mit Emil zu Hause)

Vorher: neueste Versionen auf Pixel, iPad und PC; Pixel-Testmodus an; alle im selben WLAN;
Resona auf Pixel/iPad im Vordergrund.

1. [ ] Desktop: Einstellungen › Heimnetz-Sync einschalten, „Gerät koppeln“ → Pixel scannt den QR-Code → beide zeigen das andere Gerät.
2. [ ] iPad koppelt mit dem Pixel (Code auf dem Pixel zeigen, am iPad eintippen).
3. [ ] Like auf dem Pixel → nach „Jetzt abgleichen“ auf Desktop und iPad gelikt.
4. [ ] Neue Playlist auf dem Desktop (Song › Neue Playlist) → erscheint auf Pixel und iPad.
5. [ ] Einen Song auf dem iPad abspielen (> 30 s) → im Verlauf von Desktop und Pixel.
6. [ ] Konflikt: WLAN am iPad aus, auf iPad und Desktop derselben Playlist je einen anderen Song hinzufügen, WLAN an, abgleichen → beide Songs überall, Protokoll zeigt „zusammengeführt“.
7. [ ] Löschen: Playlist auf dem Pixel löschen → verschwindet auf Desktop und iPad.
8. [ ] Offline: Desktop-Sync aus, Like auf dem Pixel, Desktop-Sync wieder an → Like kommt an.
9. [ ] Gerät entfernen: am Desktop das iPad entfernen → iPad meldet „abgelehnt“, Neu-Koppeln klappt.
10. [ ] Sicherheit: Sync am Pixel aus → `nc -z <pixel-ip> 47321` vom PC scheitert; Code nach 10 Min. abgelaufen.
11. [ ] „Zuletzt synchronisiert“ und Protokoll in allen drei Apps sichtbar.
12. [ ] Desktop unter Hyprland: Glas-Look, Caelestia-Farben, HiDPI, Mini-Lyrics-Fenster, Medientasten; Screenshots per grim nach `docs/screens-desktop/`.

### Geräteergebnisse (14./15.12., Pixel + Desktop auf Emils PC)

Zweiter Durchgang 15.12. mit Android v1.0.36 und Desktop v0.1.5 (AppImage).

| # | Ergebnis | Anmerkung |
|---|---|---|
| 1 | OK | Behoben: QR zeigte die Mobilfunk-IP (jetzt nur WLAN/LAN), Firewall (ufw) ließ Port 47321 nicht durch (Regel nur fürs Heimnetz ergänzt). |
| 2 | offen | iPad, später. |
| 3 | OK | Like Pixel → Desktop. |
| 4 | OK | Gesyncte Playlists fehlten erst in der Pixel-Mediathek (bookmarkedAt), seit v1.0.34 sichtbar. |
| 5 | OK | Desktop → Pixel. Der Desktop schreibt den Verlauf beim Songwechsel. |
| 6 | OK | „R19 Konflikt“: auf beiden Geräten alle 3 Songs, Pixel-Protokoll zeigt „zusammengeführt“ (das zusammenführende Gerät protokolliert den Konflikt). |
| 7 | OK | Playlist am Pixel gelöscht → am Desktop weg. |
| 8 | OK | |
| 9 | OK | Am Desktop entfernt → Pixel abgelehnt, neu koppeln klappt. Behoben: Pixel zeigte „Code falsch“ und „nicht erreichbar“, jetzt „Abgelehnt (Gerät neu koppeln)“. |
| 10 | OK | Sync am Pixel aus → Port zu (`nc` scheitert), an → offen; Code nach 10 Min. abgelehnt. |
| 11 | OK | Desktop protokolliert auch vom Pixel gestartete Abgleiche. |
| 12 | OK | Glas, Caelestia, Klasse `resona`, Skalierung 1,5, schwebende Mini-Lyrics, Strg+F, YouTube-Suche/-Wiedergabe. |

Nach dem zweiten Durchgang behoben: Zähler bei vom anderen Gerät gestarteten Abgleichen
(zeigte die ganze Like-/Playlist-Liste als „gesendet“, jetzt nur „empfangen“), Protokolleinträge
„Gekoppelt“/„Gerät entfernt“ am Desktop, Rückfrage vor „Playlist löschen“ und „Gerät entfernen“
am Desktop, Kopplungslink füllt die Felder auch bei schon offener Sync-Seite (Android).
Vorher behoben: YouTube am Desktop gesperrt (Upstream-Netzsperre), Taps am Pixel ohne
Warteschlange, Hinweis „Aus: kein offener Port…“ auch bei An.
Screenshots: `docs/screens-desktop/` (04 und 06 alter Stand, 08–12 und pixel-01–03 vom 15.12.).

### Ideen für Runde 20

- mDNS-Suche auf Handy/iPad, damit geänderte Adressen ohne Neu-Koppeln gefunden werden.
- Sync im Hintergrund auf Android (WorkManager im WLAN) statt nur bei geöffneter App.
- Wiedergabe-Übergabe zwischen Geräten („auf dem PC weiterhören“) über den Sync-Kanal.
- Downloads und eigene Lyrics im Heimnetz teilen.
- Natives Wayland, sobald Compose/Skiko es unterstützt; Flatpak.
- Desktop: Canvas-Videos und echter Bass-Puls (eigener Analysefilter).

## Offen

- Gerätetest Pixel ↔ Desktop (auf Emils PC), iPad ↔ Desktop und Pixel ↔ iPad.
- Handy/iPad finden eine geänderte Adresse der Gegenstelle erst, wenn diese sich meldet
  (mDNS-Suche auf Handy/iPad noch nicht eingebaut; der Desktop meldet sich per mDNS an).
- Desktop nur x86_64; Flatpak später (AppImage und Arch-Paket gibt es jetzt).
- Gerätetests mit dem iPad (2 und iPad-Seite von 3–11) stehen noch aus.
