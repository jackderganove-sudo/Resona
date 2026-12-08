# Recherche Runde 14: Ideen von anderen Musik-Apps

Gleiche Datei in beiden Repos (`Resona-Android/docs/recherche-runde14.md`,
`Resona/docs/recherche-runde14.md`). Stand: 08.12.2026. Diese Runde war **nur Recherche**:
nichts wurde eingebaut, am App-Code hat sich nichts geändert. Emil wählt aus, was gebaut wird.

Grundlage für „schon vorhanden“ waren `docs/angleichung.md` und `docs/progress-runde13.md`
sowie ein Abgleich mit dem Code. So stellte sich heraus, dass Resona Romanisierung,
Interludien-Punkte und Hintergrundgesang aus TTML schon kann, auch wenn einzelne Quellen
das als neu meldeten.

**Lizenzen kurz:** Beide Resona-Repos stehen unter GPL-3.0. Code aus GPL-3.0-Projekten
(Metrolist, SimpMusic, PixelPlayerOSS) dürfte daher grundsätzlich übernommen werden, aber nur
mit Herkunftsangabe und nach Prüfung von „only“ gegenüber „or later“ sowie der Lizenzen der
Abhängigkeiten. Namida (eigene EULA), PixelPlayer-Hauptrepo (proprietär, Quelltext nur
einsehbar), Obsidian Music (kein Quellcode veröffentlicht), Oto Music und Lyric Glow
(proprietär) liefern **nur Ideen**. Aus der freien Suche: Spool, Kaset, AirLyrics und Pear
Desktop stehen unter MIT (übernehmbar mit Lizenzhinweis), die AMLL-Bibliothek unter AGPL-3.0
(nur für einen Desktop sinnvoll, der dann selbst AGPL würde), die AMLL-TTML-Datenbank unter
CC0. Echte Songtexte stehen in diesem Dokument nicht, auch nicht
aus Screenshots.

Inhalt:
1. [Apps im Einzelnen](#1-apps-im-einzelnen)
2. [Gesamtliste aller Ideen](#2-gesamtliste-aller-ideen)
3. [Top 10](#3-top-10)
4. [Lyrics-Effekte (Lyric Glow, Obsidian Music)](#4-lyrics-effekte)

Legende: Nutzen hoch/mittel/niedrig · Aufwand S (< 1 Tag), M (einige Tage), L (Woche+) ·
Plattform iPad/Android/Desktop · Status vorhanden/teilweise/neu (gemessen an Resona).

---

## 1. Apps im Einzelnen

### Metrolist
- **Kurz:** YouTube-Music-Client aus der InnerTune/OuterTune-Familie. Seit v14 (11/2026)
  eine Kotlin-Multiplatform-Neufassung für Android, iOS/iPadOS und Desktop (Windows, macOS,
  Linux als AppImage, Flatpak, AUR, Nix). Sehr aktiv: v14.1.0 am 03.12.2026, ca. 16k Sterne.
- **Lizenz:** GPL-3.0 (Dateiköpfe ohne „or later“, also eher als only behandeln). Die
  Wort-Animation „Braccato“ ist ein Port von better-lyrics/braccato (MIT).
- **Links:** https://github.com/MetrolistGroup/Metrolist · https://metrolist.cc ·
  https://github.com/MetrolistGroup/innertubex
- **Highlights:**
  - Ein Codebestand für drei Plattformen.
  - Desktop mit eigenem FFmpeg-Decoder und PipeWire-Ausgabe.
  - „Device Connect“: Übergabe zwischen eigenen Geräten im LAN.
  - Casting ohne Google-Dienste (Cast, FCast, DLNA, Sonos).
  - Parametrischer EQ mit AutoEQ.
  - Lyrics-Editor mit Wort-Timings und 5 Wort-Animationsstilen.
  - Filter für KI-Musik.
  - Viele Importquellen.
  - Kurios: Ambientelicht im Auto in Coverfarben.

| Idee | Wie Metrolist es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Device Connect | **Verbindung:** Geräte finden sich per mDNS und verbinden sich über WebSocket.<br>**Pairing:** ECDH-Schlüsseltausch plus AES-GCM; beide Geräte zeigen einen Code, der bestätigt wird.<br>**Wiedergabe:** Nur das Zielgerät spielt hörbar ab, die anderen sind Fernbedienungen. Die Queue hat Revisionsnummern; Fähigkeits-Flags beschreiben, was ein Gerät kann.<br>**Fundstelle:** `shared/deviceconnect/*`, `docs/device-connect.md` | Technik | hoch | L | alle | neu |
| Casting ohne GMS | Eigene Sessions für Cast, FCast, DLNA und Sonos. Ein lokaler Proxy liefert die YouTube-Streams an die Empfänger (`CastProxyServer`, `DlnaSession` …). | Player | hoch | L | Android/Desktop | neu |
| Desktop-Architektur | **Oberfläche:** Compose Desktop.<br>**Audio:** FFmpeg-Decoder mit eigener PCM-Kette, darin EQ, Lautheit und Crossfade. Ausgabe über PipeWire, Java Sound als Rückfall.<br>**System:** Mediensteuerung des Systems, Tray, abgelöstes Mini-Fenster mit Lyrics, Flatpak-Portal. | Desktop | hoch | L | Desktop | neu |
| Lyrics auf Musikvideo umrechnen | Läuft die Videofassung (anderes Intro), werden die Wörter per Sequenz-Alignment den YouTube-Untertiteln zugeordnet; daraus entstehen Versatz-Blöcke. `MusicVideoMatcher` erkennt Live- und Remix-Fassungen. | Lyrics | mittel | M | Android/iPad | neu |
| Lyrics-Editor + 5 Wort-Stile | **Editor:** Text, Zeilen- und Wortzeiten sowie Sänger lassen sich bearbeiten; manuelle Änderungen überleben einen Quellenwechsel.<br>**Wort-Stile:** Apple, Braccato, Expressive, Simple und aus.<br>**Kontrast-Scrim:** Eine Abdunkelung hinter dem Text richtet sich nach der Helligkeit des Covers. | Lyrics | mittel | M | Android/iPad | teilweise (Selbst-Sync per Tippen, keine Wort-Bearbeitung, ein Stil) |
| Lokale Spracherkennung steuert KI-Übersetzung | **Romanisierung:** über die Bibliothek glyphmind, Wörterbücher werden bei Bedarf geladen (SHA-256-geprüft).<br>**Übersetzung:** Die automatische KI-Übersetzung startet erst, wenn eine Zeile sicher fremdsprachig ist. | Lyrics | mittel | S–M | alle | teilweise (Romanisierung vorhanden) |
| Inhaltsfilter | **KI-Musik:** Eine Community-Liste mit KI-generierten Künstlern wird herausgefiltert.<br>**Sperren:** eigene Sperren für Künstler, Songs und Podcasts mit Rückgängig.<br>**Modi:** „nur explizit“ und „nur SFW“.<br>**Wirkung:** Die Filter greifen in Startseite, Radio und Statistik. | Entdecken | mittel | S | alle | neu |
| Radio ohne Wiederholungen | Die App merkt sich die letzten 500 Radio-Vorschläge, blättert bis zu 10 Seiten weiter und stellt schon gehörte Songs nach hinten. Ein Schalter stellt auf den „klassischen“ YouTube-Modus zurück (`RadioRecommendationHistory`). | Entdecken | hoch | S | alle | neu |
| Parametrischer EQ + AutoEQ + Limiter | Biquad-Kette mit frei verschiebbaren Bändern (±30 dB) und Preamp, durchsuchbarer AutoEQ-Index, Limiter erst bei anhaltender Übersteuerung, Live-Spektrum. | Player | mittel | M | alle | teilweise (10 Bänder pro Gerät) |
| Kleine Player-Automatiken | Stille überspringen bzw. kürzen, Pause bei Lautstärke 0, Start bei Bluetooth-Verbindung, Fehler automatisch überspringen (begrenzte Versuche), QS-Kachel für Musikerkennung. | Player | mittel | S | Android (teils iPad) | neu |
| Speed Dial mit Würfel | Raster angehefteter Playlists, Alben und Künstler; ein Würfel startet zufällig einen davon, mit Haptik. | Design | mittel | S | Android/iPad | neu |
| Mehr Importe + geplante Backups | Playlists aus Apple Music, Deezer, Tidal und Amazon; Backups fremder Clients (InnerTune, ViMusic, SimpMusic …); Backup nach Zeitplan und vor jedem Update; ListenBrainz. | Bibliothek | mittel | M | alle | teilweise |

### SimpMusic
- **Kurz:** YouTube-Music-Client in Kotlin/Compose Multiplatform für Android und Desktop.
  Auf dem Desktop spielt libmpv über JNA. Sehr aktiv: v2.7.0 am 27.11.2026, ca. 14k Sterne.
- **Lizenz:** GPL-3.0 (only oder or-later ist unklar), Core-Repo ebenfalls GPL-3.0. Für die
  Media-Controls-Bibliothek `org.simpmusic:jmtc` wurde keine Lizenz gefunden.
- **Links:** https://github.com/maxrave-dev/SimpMusic · https://github.com/maxrave-dev/core ·
  https://www.simpmusic.org/docs · https://f-droid.org/en/packages/com.maxrave.simpmusic/ ·
  https://api-lyrics.simpmusic.org/v1/
- **Highlights:**
  - Echter Linux-Desktop-Client: MPRIS, Tray, eine Instanz, Mini-Player-Fenster, AppImage.
  - Library-Sync Telefon ↔ Desktop per QR-Kopplung, ohne Server.
  - Eigene Lyrics-Datenbank mit Crowdsourcing.
  - AutoMix mit Strukturanalyse.
  - 8D-Audio mit Kopfmodell.
  - Player-Stil im SoundCloud-Look mit Waveform und Kommentaren.

| Idee | Wie SimpMusic es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Library-Sync ohne Server | **Kopplung:** einmal per QR.<br>**Verbindung:** direkt im WLAN oder über Tailscale (Port 48517).<br>**Inhalt:** Likes, Künstler, Alben, Playlists und 1 Jahr Verlauf.<br>**Technik:** Änderungsprotokoll mit syncIds, Regeln für Konflikte zwischen Löschen und Bearbeiten, Backup vor dem ersten Abgleich. Den Login kann das Telefon per QR übergeben (`SyncEngine`, `PairedSyncServer`). | Bibliothek | hoch | L | Android+Desktop (iPad denkbar) | neu |
| Linux-Systemintegration | **Mediensteuerung:** MPRIS; der DesktopEntry muss exakt zur .desktop-Datei passen, sonst zeigt GNOME das falsche Icon.<br>**Tray:** mit Mini-Player, der Tooltip zeigt den Titel.<br>**Sonstiges:** eine einzige Instanz, Deep-Links `simpmusic://`. | Desktop | hoch | M | Desktop | neu |
| Mini-Player-Fenster | Rahmenlos, immer im Vordergrund, Position wird gespeichert. Das Layout wächst mit der Breite: Steuerung → Cover → Like/Lautstärke → Text und aktuelle Lyrics-Zeile. Bedienbar mit Leertaste und Pfeiltasten. | Desktop | hoch | M | Desktop | neu |
| Desktop-Technik libmpv | **Anbindung:** JNA an die libmpv-C-API.<br>**Video:** YouTube-Audio und -Video per mpv-EDL zusammengeführt, Software-Rendering in ein Compose-Image.<br>**Bauen:** libmpv in Docker gebaut, gepackt als AppImage.<br>**Frame-Governor:** ohne Fokus FPS-Deckel, minimiert keine Animationen. | Desktop | hoch | L | Desktop | neu |
| AutoMix mit Strukturanalyse | **Analyse:** Tempo per Beat-Grid-Comb, Beats per DP-Tracker, Abschnitte über Lautheitssprünge, Drop-Hälften.<br>**Übergang:** Ausblenden übers Outro, Einstieg am Intro-Ende; BPM und Tonart von Tidal, abgeglichen per Camelot-Rad. | Player | mittel | L | Android+Desktop | teilweise (Smart Mix, Drop-Sprung) |
| Lyrics zurückgeben | **Beiträge:** Eigene Lyrics (zeilen- oder wortweise) und Übersetzungen hochladen, abstimmen, löschen.<br>**Technik:** Schreibzugriffe sind mit HMAC signiert. | Lyrics | mittel | M | alle | teilweise (Resona liest SimpMusic-Lyrics, gibt nichts zurück) |
| Animierter Lyrics-Hintergrund mit Bass-Puls | Nachbau der Apple-Music-„LyricsScene“: 4 Coverkopien drehen sich langsam unter starkem Blur bei hoher Sättigung. Optional schwillt das Bild beim Bass an. Höchstens 30 fps, bei Pause steht es still (`LyricsFlowBackground`). | Design | mittel | S–M | alle | teilweise (Farbverlauf, Canvas) |
| Waveform-Seekbar + zeitgestempelte Kommentare | **Waveform:** aus RMS berechnet und auf der Platte zwischengespeichert.<br>**Kommentare:** YouTube-Kommentare mit Zeitangabe erscheinen auf der Waveform, Antippen springt an die Stelle. | Player | mittel | M | alle | neu |
| Radio-Builder + Replay Mix | **Radio-Builder:** Künstler, Songs und Genres mischen, Regler für Vielfalt und Entdeckung, speicherbar.<br>**Replay Mix:** die Meistgespielten der Woche bzw. des Monats, täglich neu.<br>**Dislike:** wird an YouTube Music gemeldet. | Entdecken | mittel | M | alle | neu |

### PixelPlayer (PixelPlayerHQ) und PixelPlayerOSS
- **Kurz:** Player für lokale Musik auf Android mit konsequentem Material 3 Expressive
  (Compose, Media3 mit FFmpeg). Das Haupt-Repo wird laut README nicht mehr gepflegt und lebt
  im Play Store weiter. Aktiv ist der FOSS-Fork PixelPlayerOSS (0.4.0 vom 17.10.2026, auf
  F-Droid, mit Navidrome und Jellyfin). Daneben gibt es einen Desktop-Ableger in Compose
  Desktop.
- **Lizenz:**
  - Haupt-Repo: proprietär, Quelltext nur einsehbar; Beiträge vor dem 12.05.2026 stehen unter MIT.
  - PixelPlayerOSS: GPL-3.0-or-later.
  - Desktop-Ableger: GPL-3.0.
  - Die Fundstellen unten stammen aus dem GPL-Fork.
- **Links:** https://github.com/PixelPlayerHQ/PixelPlayer ·
  https://github.com/PixelPlayerHQ/PixelPlayerOSS ·
  https://f-droid.org/packages/com.lostf1sh.pixelplayeross/ ·
  https://github.com/adlifarizi/PixelPlayerDesktop
- **Highlights:**
  - M3-Expressive-Formen und Morphs, Cover-Collage in Shapes.
  - Übergänge pro Playlist und pro Songpaar, tempobasierter Crossfade.
  - Offline-Mix-Composer aus Freitext.
  - Viel Akku- und Leistungsarbeit.
  - Quick-Settings-Kacheln.
  - Wear-OS-App im proprietären Haupt-Repo.

| Idee | Wie PixelPlayer es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Übergänge pro Playlist und Songpaar | **Regeln:** global, als Playlist-Standard oder für ein Paar „A → B“.<br>**Einstellungen:** Modus, Dauer und Kurve für Ein- und Ausblenden getrennt (linear, exp, log, S-Kurve).<br>**Gültigkeit:** Eine Paar-Regel gilt nur, solange die beiden Songs aufeinander folgen (`TransitionRuleEntity`, `TransitionController`). | Player | mittel | M | alle | neu |
| Crossfade nach Tempo | **Tempo:** Halb- und Doppeltempo gelten als gleich.<br>**Übergang:** Bei ±4 % Abweichung taktgenau, bei ±10 % länger, sonst normal; die Fade-Länge wird auf ganze Takte gerundet (`SmartCrossfadePlanner`).<br>**Für Resona:** fehlt die BPM-Quelle, sie müsste per Analyse bestimmt und zwischengespeichert werden. | Player | mittel | M–L | alle | teilweise (Smart Mix ohne Tempo) |
| Audio-Lesezeichen | Positionen in langen Tracks mit Name speichern (Sets, Mixe), eigener Screen dafür, Teil des Backups (`AudioBookmarkEntity`). | Bibliothek | mittel | S–M | alle | neu |
| Offline-Mix-Composer | **Eingabe:** Freitext wie „rock but not metal“, „like <Playlist>“, Jahrzehnte, Stimmung, dazu Regler für Energie und Länge.<br>**Auswahl:** Bewertung nach Hörgewohnheiten, Umsortierung für Vielfalt.<br>**Genres:** fehlende Genres aus einer Wikidata-Tabelle (CC0) (`MixComposerSheet`, `OfflineMixRanker`). | Entdecken | hoch | M–L | alle | teilweise (KI-Mixe brauchen einen API-Schlüssel) |
| Expressive Scrollleiste | Ziehbare Leiste mit Blase, die je nach Sortierung den Buchstaben oder das Jahr zeigt, mit animiertem Rand (`ExpressiveScrollBar`). | Design | mittel | S–M | Android/iPad | neu |
| Expressive Formen im UI | **Formen:** Cover-Collage in M3-Shapes mit 10 Mustern; Listen als Block mit runden Außenecken.<br>**Morph:** Play/Pause verwandelt die Form, statt überzublenden.<br>**Leistung:** Formen-Cache (`RoundedStarShape`, `MorphingPlayPauseIcon`, `ShapeCache`). | Design | mittel | M | Android/iPad | teilweise (Eckenradius) |
| Wort-Highlight-Stile, „Pop“, reduzierte Bewegung | **Stile pro Silbe:** sofort, Fade oder Verlauf mit weicher Kante.<br>**Pop:** ein kurzer Pop beim Wortstart, nur im Graphics-Layer.<br>**Barrierefreiheit:** reduzierte Bewegung wird beachtet.<br>**Leistung:** Nur das aktive Wort liest die Position (`LyricsWordHighlight`). | Lyrics | mittel | M | alle | teilweise (ein Stil) |
| Akku: Ruhe-Rendering + Audio-Offload | Pausierter Player zeichnet nicht mehr pro Frame, die Wellenleiste stoppt außerhalb des Bildschirms, Audio-Offload mit Erkennung von Hängern und Rückfall nach 1,5 s. | Technik | hoch | S–M | Android | neu (bei Resona prüfen) |
| Eingebauter Leistungsrekorder | Opt-in: Main-Thread-Stalls und Lade-Zeiten werden erfasst, daraus entsteht ein teilbarer Bericht (`MainThreadStallMonitor`). Messen ohne adb. | Technik | mittel | M | Android/iPad | teilweise (Fehlerprotokoll) |
| QS-Kacheln + Schnellplayer | **Kacheln:** „Shuffle all“ und „Letzte Playlist fortsetzen“.<br>**Schnellplayer:** schwebender Player für Audiodateien aus anderen Apps.<br>**Uhr:** Wear-App (proprietär, nur als Idee). | Player | mittel | S / L | Android | neu |

### Namida
- **Kurz:** Musik- und Videoplayer in Flutter. Er spielt lokale Dateien, YouTube/YT Music,
  Subsonic, Jellyfin und WebDAV. Läuft auf Android, Windows und Linux, iOS/macOS als Beta. Sehr
  aktiv: v8.6.7 am 20.11.2026, ca. 7k Sterne.
- **Lizenz:** keine OSI-Lizenz, sondern eine eigene EULA („source available“), SPDX etwa
  `LicenseRef-Namida-EULA`. Nutzung nur privat oder für Beiträge zu Namida, also **nur Ideen**.
- **Links:** https://github.com/namidaco/namida · https://namida.app · https://docs.namida.app
- **Highlights:**
  - Verlauf als Kern: bearbeitbar, importierbar, „Most Played“ für beliebige Zeiträume.
  - Generatoren aus dem eigenen Verlauf.
  - Beat-Matching-Crossfade mit Tonart.
  - Smart Playlists mit Regeln.
  - Listening Parties und Sync im LAN.
  - Audio-reaktive Effekte.
  - Desktop mit Tray, Hotkeys und schwebenden Lyrics.

| Idee | Wie Namida es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Beat-Matching-Crossfade + Shuffle nach Tempo/Tonart | **Analyse:** BPM, Beat-Grid und Tonart werden im Hintergrund analysiert; Tags haben Vorrang.<br>**Rückfall:** ohne stabiles Grid normales Crossfade.<br>**Shuffle:** wählt aus wenigen Zufallskandidaten den, der im Tempo nah liegt und auf dem Camelot-Rad passt. | Player | hoch | L | alle | teilweise |
| Verlauf-Import | **Quellen:** Last.fm, Spotify Extended History, ListenBrainz, Apple Music, YouTube-Takeout (JSON und HTML).<br>**Abgleich:** über Titel und Künstler, nicht zugeordnete Einträge erscheinen in einer Liste. | Bibliothek | hoch | M | Android/iPad | teilweise (nur gespeicherte Spotify-Songs) |
| „Most Played“ für frei wählbare Zeiträume | Tag ±n, Woche oder eigener Bereich; ein Slider springt zum vorherigen oder nächsten Zeitraum, jedes Hören verlinkt auf seinen Zeitraum. | Bibliothek | mittel | M | alle | teilweise (Statistik, Jahresrückblick) |
| Generatoren aus dem Verlauf (ohne LLM) | **„Lost Memories“:** um dieses Datum vor n Jahren Gehörtes.<br>**Tageszeit-Mix:** was man zu dieser Uhrzeit hört.<br>**„Ähnlich“:** Songs, die oft im 2-Stunden-Fenster um den aktuellen Song liefen.<br>**Weitere Mixe:** „Underrated“, „Lost partners“. | Entdecken | hoch | M | alle | neu |
| Smart Playlists mit Regeln | **Filter:** Text, Zahlen, Datum (auch relativ), Hörzahl pro Monat.<br>**Steuerung:** Limits, mehrstufige Sortierung, „täglich zufällig“.<br>**Verhalten:** aktualisiert sich live, dieselben Regeln gelten in der Suche, auf die Startseite pinnbar. | Bibliothek | hoch | L | alle | neu |
| Lesezeichen + A-B-Schleife | Marken auf der Seekbar, Bereich als Schleife wiederholen, Kapitel auch für lokale Dateien. | Player | mittel | M | alle | neu |
| Warteschlangen-Extras | Einfügen nach dem zuletzt Eingefügten, Track n-mal wiederholen, „Stopp nach diesem Track“, Restdauer der Queue, „Shuffle all“ am Ende, gespeicherte Queues fortsetzen, n ähnliche Songs einfügen. | Player | mittel | S–M | alle | neu |
| Long-Press-Gesten | Long-Press auf „Weiter“ spielt mit 2× Tempo, Long-Press auf „Zurück“ springt auf 0, Zeitanzeige spult, Tippen und Long-Press auf das Cover sind frei belegbar. | Player | mittel | S | Android/iPad | neu |
| Audio-reaktive Effekte | Cover und Partikel pulsieren mit dem Pegel, „Party Mode“ mit Leuchtrand, Szenen (Glühwürmchen, Aurora) als Hintergrund, Visualizer ohne Lyrics. Animationen werden nach dem Einschwingen statisch. | Design | mittel | M | alle | teilweise |
| Desktop + LAN-Sync | **Desktop:** Tray, globale Hotkeys, schwebendes Lyrics-Fenster, Now-Playing-Webhooks, AppImage/Flatpak/deb/rpm.<br>**Sync:** im LAN mit Discovery, Pairing und Fingerprints. | Desktop | hoch | L | Desktop+alle | neu |

Kleiner: „Audio Path“-Ansicht des Signalwegs, Pause bei Anruf oder Lautstärke 0, Fortsetzen
beim Einstecken des Headsets, explizite Songs überspringen, parametrischer EQ mit
AutoEQ-Import.

### Obsidian Music
- **Kurz:** Streaming-Player für Android (Compose, Media3) mit YouTube Music und Spotify als
  Quellen, dazu Canvas und Glas-Optik. Sehr aktiv: v3.5.1 am 05.12.2026, ca. 500 Sterne. Laut
  README mit einem KI-Agenten entwickelt.
- **Lizenz:** LICENSE ist eine unausgefüllte Apache-2.0-Vorlage, das Repo enthält aber
  **keinen Quellcode** (nur README, Bilder, Update-Feed und APKs). Daher wie Closed Source
  behandelt: nur README, Release-Texte und Screenshots ausgewertet, die APK nicht angefasst.
- **Links:** https://github.com/Varun7009/Obsidian-Music ·
  https://github.com/Varun7009/Obsidian-Music/releases ·
  Screenshots https://github.com/Varun7009/Obsidian-Music/blob/main/Preview/Lyrics.jpg,
  …/Preview/Player.jpg, …/Preview/Pill.jpg
- **Highlights:**
  - Lyrics im Apple-Music-Stil mit Glühen pro Silbe und Interludien-Punkten im Takt.
  - Zweiter Lyrics-Stil mit Regen und Glow.
  - Übergang Canvas → Lyrics bei 120 fps mit GPU-Blur.
  - Wählbare Animationen beim Songwechsel.
  - Bewegungssystem „Jelly-Fluid“.
  - Audio-Pipeline-Dialog.
  - Samsung Now Bar.

| Idee | Wie Obsidian es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Silben-Glow, der abklingt | Gesungene Buchstaben leuchten kurz auf und gehen dann in ruhiges Weiß über, ohne Nachglühen. Die Animation endet hart am Ende-Zeitstempel. | Lyrics | hoch | M | alle | neu |
| Interludien-Punkte im Takt | Drei Punkte, jeder auf das Songtempo getaktet, laufen auch über ein Crossfade weiter. | Lyrics | mittel | S–M | Android/iPad | teilweise (Punkte vorhanden, nicht im Takt) |
| Atmosphärischer Lyrics-Stil | Zweiter Stil mit animiertem Regen und Glow hinter dem Text. | Lyrics/Design | mittel | M | alle | neu |
| Wählbare Songwechsel-Animation | „Classic“ (Überblenden) oder „Sketch Wave“, früher ein 3D-Perspektiv-Wischen mit Blur; Titel und Interpret mit eigenem Timing. | Design | mittel | M | Android/iPad | neu |
| Lyrics-Quelle als Pill | Glas-Pill unten mit Quellenname, Badge „SYNC“ und Pfeil zum schnellen Quellenwechsel; Shimmer, solange geladen wird. | Lyrics | mittel | S | Android/iPad | teilweise (Quelle wählbar, aber versteckt) |
| Sofort laden, später korrigieren | Lyrics kommen sofort. Sobald die genaue Dauer bekannt ist, prüft ein zweiter Schritt, ob sie passen, und tauscht sie sonst aus. | Lyrics | mittel | S | Android/iPad | neu |
| Audio-Pipeline-Dialog | Antippen des Qualitäts-Badges zeigt Decoder, Bit-Tiefe und Samplerate. „Bit-perfect“ gibt es nur ohne DSP, Crossfade und Spatial Audio. | Player | mittel | S | Android | teilweise (Codec-Zeile) |
| Motion-Tokens „Jelly-Fluid“ | Text blendet von Unschärfe auf scharf ein, Tasten geben beim Drücken federnd nach, Sheets morphen. | Design | mittel | S–M | alle | teilweise |
| Transliterations-Suche | Treffer über Schriftgrenzen hinweg (Latein ↔ Devanagari u. a.). | Entdecken | niedrig | M | alle | neu |
| Spotify-Import ohne Login | Playlists und Alben über einen anonymen Abruf, danach Abgleich mit YouTube Music über Dauer, Interpret und Cover. | Bibliothek | mittel | M | Android/iPad | teilweise |

### Oto Music
- **Kurz:** Closed-Source-Player für lokale Musik auf Android (`com.piyush.music`), über
  1 Mio. Downloads, 4,6 Sterne. Version 5.0/5.1 (Juli 2026) brachte Material You Expressive,
  eine neue FFmpeg-Engine und AutoEq. Zuletzt 5.1.8 (09/2026).
- **Lizenz:** proprietär, Freemium („Oto+“). Ausgewertet nur Store-Seite, Changelogs und
  Reviews, nicht dekompiliert.
- **Links:** https://play.google.com/store/apps/details?id=com.piyush.music ·
  https://alternativeto.net/software/oto-music/about
- **Highlights:**
  - FFmpeg-Engine: Dolby/DTS, echtes Gapless, Cast.
  - EQ mit 10, 16 oder 32 Bändern, AutoEq, ReplayGain.
  - Lyrics- und Tag-Editor.
  - Now-Playing-Themes, z. B. „Editorial Blur“ mit treibendem Cover.
  - Startseite anpinnen und umsortieren.
  - In-App-Updates.
  - Wisch-Gesten überall im Player.

| Idee | Wie Oto es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| AutoEq-Kopfhörerprofile | Kopfhörermodell wählen, dazu wird eine Korrekturkurve aus der AutoEq-Datenbank geladen. Für Resona: ein Preset für das jeweilige Ausgabegerät, gefunden über den Bluetooth-Namen. | Player | hoch | M | alle | neu |
| Fade bei Pause/Fortsetzen | Beim Pausieren und Fortsetzen läuft die Lautstärke kurz weich herunter bzw. hoch. | Player | mittel | S | alle | neu |
| Lyrics-Editor | Text in der App korrigieren oder einfügen; die Sync-Zeiten bleiben erhalten, gespeichert pro Song. | Lyrics | mittel | M | Android/iPad | neu |
| „Editorial Blur“ | Stark weichgezeichnetes Cover, das langsam als Hintergrund treibt. Ein Gegenstück für Songs ohne Canvas. | Design | mittel | M | alle | teilweise |
| Wisch-Gesten im ganzen Player | Wischen an beliebiger Stelle wechselt den Song, vom unteren Rand nach oben öffnet die Queue. | Design | mittel | S | Android/iPad | neu (bei ArchiveTune prüfen) |
| Startseite anpinnen/umsortieren | Favoriten anpinnen, Reihen per Drag & Drop umsortieren, Tabs und Rastergröße einstellbar. Für Resona: YTM-Abschnitte ausblenden und ordnen. | Entdecken | mittel | M | alle | neu |
| In-App-Update per Tippen | Laden im Hintergrund, Installation per Tippen über die PackageInstaller-Session-API. | Technik | mittel | S | Android | teilweise (nur Hinweis) |
| Eigene Playlist-Cover + M3U | Cover für eigene Playlists; Ex- und Import als Datei, auch mehrere auf einmal. | Bibliothek | niedrig | S | alle | neu |
| Lautstärke-Boost, „auf Position N“ | Wünsche aus den Reviews: Pegel über 100 % (LoudnessEnhancer) und einen Song direkt auf Platz N verschieben. | Player/Bibliothek | mittel | S | alle | neu |
| 16/32 EQ-Bänder, Surround | Feinere Bänder sowie Bass- und Surround-Drehregler. | Player | niedrig | M | alle | teilweise |

### Lyric Glow (LyricGlow)
- **Kurz:** Begleit-App für Android, die selbst nichts abspielt. Sie zeigt synchronisierte
  Lyrics zu dem, was in einem anderen Player läuft: auf dem Sperrbildschirm bzw. AOD, als
  schwebendes Overlay, in einer Benachrichtigung, als Widget und auf Wear OS. Aktiv: Update am
  03.12.2026, über 10.000 Downloads, 4,2 Sterne.
- **Lizenz:** proprietär, Freemium (Premium als einmaliger Kauf). Ausgewertet nur Store-Seite,
  Website-Demo und der Test von Beebom.
- **Links:** https://play.google.com/store/apps/details?id=com.exodus.lyricglow ·
  https://www.lyricglow.com/ ·
  https://gadgets.beebom.com/stories/i-found-an-app-that-brings-beautiful-lyrics-to-android-lock-screen
- **Highlights:**
  - Lyrics über dem Sperrbildschirm.
  - Schwebende Lyrics-Blase.
  - 6 Wort-Effekte.
  - Visualizer in 6 Stilen.
  - Theme-Engine mit 14 Verläufen.
  - Wahl der Schrift: original oder romanisiert.
  - Ordner für eigene .lrc/.elrc-Dateien.
  - Wear-OS-Begleit-App.
  - Effekt-Details siehe [Abschnitt 4](#4-lyrics-effekte).

| Idee | Wie Lyric Glow es macht | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Lyrics auf Sperrbildschirm/AOD | Vollbild über dem Keyguard, startet optional beim Ausschalten des Bildschirms. Echtes Schwarz, Dimmen, Pixel-Shift; Elemente lassen sich anordnen. | Lyrics | hoch | M | Android | neu |
| Schwebendes Lyrics-Fenster | Verschieb- und skalierbares Popup über jeder App. Auf dem Desktop wäre das ein „Always on top“-Mini-Lyrics-Fenster. | Lyrics | hoch | M | Android/Desktop | neu |
| Lyrics in Benachrichtigung und Widget | Die aktuelle Zeile erscheint in der Benachrichtigung und im Widget, das bei Stille „Idle“-Szenen zeigt. | Lyrics | mittel | S–M | Android | teilweise (Widgets ohne Lyrics) |
| Wählbare Wort-Effekte + geschätztes Wort-Timing | Bounce, Colour Fade (gefederte Füllkante), Wipe, Glow, Pulse, Wave. Bei reinen Zeilen-Lyrics werden die Wortzeiten aus der Zeilendauer geschätzt. | Lyrics | hoch | M | alle | teilweise |
| Verlauf über die ganze Zeile | Ein Farbverlauf liegt über der ganzen Zeile, jedes Wort zeigt seinen Ausschnitt; der Akzent ist der mittlere Farbstopp. | Design | mittel | S | alle | teilweise |
| Visualizer hinter den Lyrics | 6 Stile. Resona könnte echte Pegel per FFT direkt aus der Audiokette nehmen (Media3-AudioProcessor bzw. mpv), ganz ohne Mikrofon. | Design | mittel | M | alle | neu |
| Standby-/Nachttisch-Layout | Editor für Lyrics, Uhr, Wetter, Foto und Cover. Passend für das iPad im Querformat und den Desktop. | Player | mittel | M–L | alle | neu |
| Ordner für eigene Lyrics-Dateien | Ein Ordner mit .lrc/.elrc/.srt/.txt hat Vorrang vor allen Online-Quellen. | Lyrics | mittel | S | alle | neu |
| Schrift-Präferenz bei der Suche | Original oder romanisiert (Hindi, Japanisch, Koreanisch …); die Suche bevorzugt die passende Fassung. | Lyrics | mittel | S–M | alle | teilweise (Romanisierung vorhanden) |
| Lyrics-Begleitmodus für fremde Player | Ein Notification-Listener bzw. die Media-Session liefert Titel und Länge anderer Player. Auf dem Desktop ginge das über MPRIS. | Lyrics | mittel | M | Android/Desktop | neu |
| Latenzausgleich pro Ausgabegerät (Bluetooth) | Levyra | mittel | S | alle | teilweise |
| Lyrics-Manager: unsichere Zuordnungen prüfen, ein Lyrics-Satz pro Song über Releases | Lyrimuse | mittel | M | alle | neu |
| Song-Bedeutungen bzw. Erklärung per (lokalem) Sprachmodell | Orpheon, Kaset | mittel | M | alle | neu |
| Lyrics als zweiter Bildschirm im LAN / OBS-Quelle | Lyrimuse | mittel | M | Desktop/Android | neu |

### Freie Suche: weitere Apps
Gesucht auf GitHub, Reddit (r/androidapps, r/fossdroid, r/sideloaded), F-Droid, IzzyOnDroid
und in AltStore-Quellen, beschränkt auf die letzten 12 Monate. Angaben zu Sternen, Lizenz und
Release stammen aus der GitHub-API und den READMEs. Echo Music, LastWave und Mochy bieten
„Lossless-/320-kbps-Addons“ über fremde Server an; das ist bewusst **nicht** als Idee
aufgenommen.

#### YouTube-Music-Clients

**Echo Music.** Android-Client (Kotlin/Compose) mit eigener Desktop-App, v1.4.10 vom
27.11.2026. Lizenz GPL-3.0.
Links: https://github.com/EchoMusicApp/Echo-Music · https://github.com/EchoMusicApp/Desktop

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Handoff Handy ↔ Desktop | Kopplung per 6-stelligem Code (alle 60 s neu) im LAN. Danach wandert die Wiedergabe samt Position zwischen den Geräten, jedes steuert das andere fern, Playlists werden alle 5 min abgeglichen. | Technik | hoch | L | alle | neu |
| Desktop-Login über das Handy | Beim Koppeln wird die Sitzung an den Desktop übergeben, dort ist kein eigener Login nötig. | Technik | mittel | M | Desktop | neu |
| Pause bei Stummschaltung, Fortsetzen bei Bluetooth | Stumm → Pause; verbinden sich die Kopfhörer wieder, läuft es weiter. | Player | mittel | S | Android | neu |
| Teilen per song.link | Ein geteilter Link öffnet den Song in jedem Dienst. | Bibliothek | niedrig | S | alle | neu |

**Spool.** YouTube-Music- und YouTube-Client in SwiftUI für iPhone, iPad und Mac (iOS 26,
Liquid Glass), Wiedergabe über den Web-Player. v1.7.2 vom 06.12.2026. Lizenz MIT.
Link: https://github.com/emoonadev/Spool

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Selbstheilende Wiedergabe | Stirbt der Wiedergabeprozess, hängt der Stream oder wechselt das Netz, geht es mit demselben Titel an derselben Stelle weiter; nach Kaltstart wird die letzte Sitzung wiederhergestellt. | Technik | hoch | M | iPad | teilweise |
| App Intents / Kurzbefehle | Playlist abspielen, suchen und abspielen, Radio starten, liken; verkettbar mit Wecker oder Shazam. | Technik | mittel | M | iPad | neu |

Der Mini-Player als Tab-Bar-Accessory (`tabViewBottomAccessory`) ist in Resona-iPad schon
vorhanden.

**Kaset.** Nativer macOS-Client (SwiftUI, WebKit-Wiedergabe), v0.15.0 vom 29.11.2026,
ca. 2,7k Sterne. Lizenz MIT. Link: https://github.com/sozercan/kaset

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Lyrics erklären per lokalem Modell | Ein Sprachmodell auf dem Gerät erklärt Text und Stimmung des Songs. | Lyrics | mittel | M | iPad | neu |
| Smart Shuffle mit Kadenz | Mischt ähnliche Titel in die Queue; wie oft und wie viele im Voraus, ist einstellbar. | Entdecken | mittel | S | alle | neu |
| URL-Schema + Browser-Erweiterung | Rechtsklick auf einen YouTube-Link im Browser öffnet ihn in der App. | Desktop | mittel | S | Desktop | neu |
| Skripting-Schnittstelle | AppleScript für Raycast/Alfred; unter Linux entspräche das MPRIS plus D-Bus-Methoden oder einer CLI. | Desktop | mittel | S | Desktop | neu |

#### Lyrics

**Lyrimuse.** macOS-App, die zu fremden Playern synchronisierte Lyrics zeigt, mit 16 Quellen
(u. a. AMLL-TTML-DB und Quellen für K-Pop, J-Pop, V-Pop). v1.15.1 vom 04.12.2026. Lizenz
GPL-3.0. Link: https://github.com/Yudaotor/lyrimuse

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Romanisierung pro Zeile | Sprache wird pro Zeile erkannt; nur eine japanische Zeile in einem chinesischen Song bekommt Umschrift. Wahlweise Furigana über Kanji, Jyutping für Kantonesisch. | Lyrics | hoch | M | alle | teilweise (Romanisierung pro Song) |
| Lyrics als zweiter Bildschirm / OBS-Quelle | Das Lyrics-Fenster ist im LAN als Webseite erreichbar (Kopplung per QR), dazu eine transparente Quelle für OBS. | Lyrics | mittel | M | Desktop/Android | neu |
| Lyrics-Manager mit „Low Confidence“-Filter | Zeigt die unsichersten automatischen Zuordnungen zur Prüfung, „erneut suchen“ für Songs ohne Lyrics, Handkorrekturen bleiben geschützt. | Lyrics | mittel | M | alle | neu |
| Ein Song = ein Lyrics-Satz | Derselbe Song aus verschiedenen Releases teilt sich Lyrics und Korrekturen. | Lyrics | mittel | M | alle | neu |
| Hörprofil „Footprint“ | Heatmap übers Jahr, Streaks, Hören nach Stunde und Wochentag, „An diesem Tag“. | Bibliothek | mittel | M | alle | teilweise |
| Für Screenshots unsichtbar | Das Overlay erscheint nicht in Aufnahmen und Bildschirmfreigaben. | Desktop | niedrig | S | Desktop | neu |

**AMLL (Apple-Music-like Lyrics).** Web-Bibliothek für eine Lyrics-Seite wie bei Apple Music
auf dem iPad, dazu fließender Hintergrund, Editor, Player (Tauri) und eine handgepflegte
Datenbank mit silbengenauen TTML-Lyrics. Bibliothek, Player und Editor AGPL-3.0, die
**TTML-Datenbank CC0-1.0**.
Links: https://github.com/amll-dev/applemusic-like-lyrics ·
https://github.com/amll-dev/amll-ttml-db · https://github.com/amll-dev/amll-editor

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| AMLL-TTML-DB als Lyrics-Quelle | Silbengenaue TTML unter CC0, rechtlich unkritisch; per Raw-URL abfragbar oder spiegelbar. | Lyrics | hoch | S | alle | neu (prüfen, ob die Better-Lyrics-Quelle sie schon nutzt) |
| Lyrics-Komponente für einen Web-Desktop | Für Tauri/Electron bringt AMLL Ansicht und Hintergrund fertig mit (AGPL beachten). | Desktop | mittel | M | Desktop | neu |
| Formate YRC/QRC/Lyricify-Syllable | Wortgenaue Formate chinesischer Dienste direkt parsen. | Lyrics | niedrig | S | alle | teilweise |

**AirLyrics.** Android-App für schwebende Lyrics über beliebigen Musik-Apps, Kern in Rust.
v1.2.11 vom 27.11.2026. Lizenz MIT. Link: https://github.com/AirLyrics/AirLyrics

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Schwebendes Lyrics-Overlay | Fenster über anderen Apps mit Sperre, Klick-Durchlass, Ausblenden bei Pause und nur über ausgewählten Apps; Steuerung über die Benachrichtigung. | Lyrics | hoch | M | Android | neu |
| Overlay-Stil-Editor mit Live-Vorschau | Schrift (auch eigene), Gewicht, Glow, Deckkraft, Übergangsanimation. | Design | mittel | S | Android | neu |

#### Player mit Design-Ideen

**Levyra.** Player für Android, Windows und Linux (lokal und YouTube), Desktop in Compose
Desktop mit libVLC und MPRIS. v3.2.9 vom 06.12.2026, ca. 3,2k Sterne. Lizenz GPL-3.0
(REUSE, einzelne Teile MIT/Apache). Link: https://github.com/LUC4N3X/Levyra-deepsound

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| AutoMix mit Beat-Erkennung per ONNX | Das Modell „Beat This!“ findet Beats und Downbeats auf dem Gerät; daraus werden tempo- und tonartbewusste Übergänge geplant. Resona hat ONNX Runtime für die KI-Sync schon an Bord. | Player | hoch | L | Android/Desktop (iPad) | teilweise (Smart Mix) |
| Queue Spaces | Mehrere benannte Warteschlangen parallel („Arbeit“, „Sport“), zwischen denen man wechselt. | Player | mittel | M | alle | neu |
| Latenzausgleich pro Ausgabegerät | Gleicht Bluetooth-Latenz für Lyrics und Visualizer aus. | Lyrics | mittel | S | alle | teilweise (Versatz global/pro Song) |
| Cover nach Gesichtern zuschneiden | Bei runden oder Plattenteller-Ansichten bleiben Gesichter im Bild. | Design | niedrig | S | alle | neu |
| Sanfter Wecker | Alarm mit langsam steigender Lautstärke. | Player | niedrig | S | Android | neu |

**Orpheon (früher Myspoti).** Player für Android, TV und Wear OS auf Basis von Erweiterungen,
Mesh-Hintergrund, überstrichene Wort-Lyrics. v1.0.0 vom 17.11.2026. Lizenz GPL-3.0.
Link: https://github.com/kota-zo/Orpheon

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Song-Bedeutungen | Eine Glühbirne zeigt die Geschichte des Songs, Long-Press auf eine markierte Zeile ihre Erklärung, übersetzt. | Lyrics | mittel | M | alle | neu |
| Rechte-Manifest für Module | Bei Installation jede Berechtigung mit Begründung; ein Update mit mehr Rechten zeigt nur die Änderung und wartet auf Bestätigung. | Technik | mittel | M | alle | teilweise (Lyrics-Module) |
| Faires Shuffle | Jeder Song läuft einmal, bevor sich einer wiederholt. | Player | mittel | S | alle | neu |

#### Linux-Desktop

**ytm-rs.** Nativer Desktop-Client in Rust (egui + rodio/Symphonia), ca. 130 MB RAM, Tray auch
unter Wayland, globale Medientasten, Mini-Player, Jam für bis zu 16 Personen. v0.4.1 vom
02.12.2026, ca. 3,4k Sterne. Lizenz GPL-3.0. Link: https://github.com/grapedjuice/ytm-rs

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| `theme.conf` für pywal/wallust/Matugen | Eine Datei setzt alle Farben; Wallpaper-Tools schreiben sie, die App übernimmt sie live. Passt zu Caelestia. | Desktop | hoch | S | Desktop | neu |
| Themes, die die ganze App umgestalten | 30 Themes (Apple Music, Spinning Record, Material 3 …) nativ nachgebaut, mit echtem Frosted Glass. | Design | mittel | L | Desktop | neu |
| Pulsierender Cover-Hintergrund | Das Cover driftet und pulsiert im Takt hinter der ganzen App. | Design | mittel | M | alle | teilweise |
| Crossfade ab Musik-Ende | Die Blende startet, wo die Musik endet, nicht bei fester Restzeit; dazu „Stille am Ende überspringen“. | Player | mittel | S | alle | teilweise |
| Spotify-Transfer mit Prüfung | Unsichere Zuordnungen kommen zur Freigabe, nach Unterbrechung geht es an der alten Stelle weiter. | Bibliothek | mittel | M | alle | teilweise |

**Limusic.** Desktop-Client mit Tauri (Rust) + SvelteKit + libmpv, entstanden als
Desktop-Nachbau der Metrolist-Engine, inzwischen mit Android-Begleit-App. v1.5.0 vom
03.12.2026. Lizenz GPL-3.0. Links: https://github.com/SimoHypers/limusic ·
https://limusic.app/lyrics/

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Karaoke durch Gesangsentfernung | Trennmodelle laufen lokal und bereiten den aktuellen und die nächsten 2 Songs vor; Cache mit Größenlimit, GPU-Beschleunigung. | Player | hoch | L | Desktop/Android | neu |
| Crowd-Lyrics pro Video-ID | Lyrics-Datenbank pro Upload, damit Zeiten exakt passen; Editor mit Loop, Zeitlupe, Duett-Sängern; Review und Votes. | Lyrics | mittel | L | alle | teilweise (Selbst-Sync nur lokal) |
| Zuordnung über exakte Länge | Wählt bei mehreren Schnittfassungen die passende; synchronisierte Lyrics schlagen Plaintext auch aus höher priorisierten Quellen. | Lyrics | mittel | S | alle | teilweise |
| Mehrere Konten gleichzeitig | Parallel angemeldet, schneller Wechsel. | Bibliothek | niedrig | M | alle | neu |

**Pear Desktop (früher th-ch/youtube-music).** Electron-Hülle um music.youtube.com mit über
40 Plugins, ca. 34k Sterne, v3.12.1 vom 15.11.2026. Lizenz MIT.
Link: https://github.com/pear-devs/pear-desktop

| Idee | Beschreibung | Bereich | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|---|
| Lokaler API-Server | REST und WebSocket zur Fernsteuerung, z. B. für Stream Deck oder Home Assistant. | Desktop | hoch | M | Desktop | neu |
| Exponentielle Lautstärke + Mausrad | Wahrgenommen lineare Lautstärke, Feinsteuerung per Mausrad mit Anzeige. | Player | mittel | S | Desktop | neu |
| Funktionen als Plugins | Jede Funktion mit Ein/Aus und eigenem Menü; erleichtert Wartung und Tests. | Technik | mittel | M | Desktop | teilweise |

**Sonora.** Nativer Multi-Dienst-Client (YouTube, Subsonic, Jellyfin, Plex, lokal) in Rust mit
GPUI (Zed-UI) und cpal. v0.52.0 vom 05.12.2026. Lizenz GPL-3.0-or-later.
Link: https://github.com/sonorahq/sonora. Ideen: deklarative Konfiguration bzw. Nix-Modul
(Desktop, niedrig, S), Quellen als getrennte Provider-Module, womit Navidrome/Jellyfin für
Resona naheliegend würden (Technik, mittel, L), Nightly-Kanal (niedrig, S).

#### Technik-Stack für den Resona-Linux-Desktop

Was andere Linux-Player nutzen: Tauon (Python, C-Backend mit miniaudio), Supersonic (Go, Fyne,
libmpv), Feishin (Electron, mpv), Amberol (GTK4/libadwaita, GStreamer). Spotube v6 ist von
Flutter auf Compose Multiplatform umgestiegen (mit Rust-Bibliothek, VLC, GraalVM).

| Option | Vorbilder | Vorteile | Nachteile |
|---|---|---|---|
| **1. Compose Desktop (Kotlin) + libmpv über JNA** (oder libVLC über vlcj) | SimpMusic, Levyra, Spotube; als KMP-Variante mit FFmpeg + PipeWire Metrolist | Übernimmt viel Android-Code (InnerTube, Lyrics-Quellen, Datenmodell, Compose-UI); mpv kennt Resona vom iPad | JVM-Speicher und Startzeit (außer GraalVM); Tray und Wayland-Fenster holprig; Glas/Blur selbst bauen |
| **2. Tauri (Rust) + Web-UI + libmpv** | Limusic | AMLL-Lyrics-Ansicht sofort nutzbar (AGPL); kleine Binärdateien; Tray, Updater, Deep-Links eingebaut | Zweite Codebasis (TS + Rust); WebKitGTK-Versionen; Blur hängt vom Compositor ab |
| **3. Nativ in Rust (egui oder GPUI)** | ytm-rs, Sonora | Sehr leicht (~130 MB), schnell, eigene Shader | Alles neu, kein geteilter Code; Accessibility und Texteingabe schwierig |
| **4. Electron + Web-Player** | Pear, Feishin | Am schnellsten fertig, MPRIS und Plugins fertig | 600+ MB RAM, abhängig von der YTM-Weboberfläche |

**Tendenz:** Option 1 mit libmpv. InnerTube-, Lyrics- und KI-Sync-Logik lassen sich aus dem
Kotlin-Code übernehmen, Crossfade- und Tempo-Filter aus der iPad-mpv-Kette übertragen. Auf
jedem Stack Pflicht: MPRIS mit Seek, Tray, Mini-Player immer im Vordergrund,
`theme.conf`/Matugen-Farben, lokaler API-Server, Flatpak plus AppImage.

---

## 2. Gesamtliste aller Ideen

Doppelte Nennungen sind zusammengefasst; „Quellen“ nennt die Apps, bei denen die Idee
auftaucht. „vorhanden“-Ideen fehlen, außer eine App macht es deutlich besser.

### Player
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| AutoEq-Kopfhörerprofile auf dem EQ pro Gerät | Oto, Metrolist, SimpMusic, Namida | hoch | M | iPad/Android/Desktop | neu |
| Parametrischer EQ, Preamp, Limiter, Spektrum | Metrolist, Namida | mittel | M | alle | teilweise |
| Casting (Cast ohne GMS, DLNA, Sonos, FCast) | Metrolist | hoch | L | Android/Desktop | neu |
| Crossfade nach Tempo/Takt, Tonart-Abgleich, AutoMix aus Songstruktur (Beat-Erkennung z. B. per ONNX-Modell) | Namida, PixelPlayer, SimpMusic, Levyra | mittel | L | alle | teilweise |
| Übergangsregeln pro Playlist und Songpaar | PixelPlayer | mittel | M | alle | neu |
| Fade bei Pause/Fortsetzen | Oto | mittel | S | alle | neu |
| Crossfade ab Musik-Ende statt fester Restzeit | ytm-rs | mittel | S | alle | teilweise |
| Karaoke: Gesang lokal entfernen (Trennmodell, vorausberechnet) | Limusic | hoch | L | Desktop/Android | neu |
| Queue Spaces (mehrere benannte Warteschlangen) | Levyra | mittel | M | alle | neu |
| Faires Shuffle, Smart Shuffle mit einstellbarer Kadenz | Orpheon, Kaset | mittel | S | alle | neu |
| Lesezeichen + A-B-Schleife | Namida, PixelPlayer | mittel | M | alle | neu |
| Warteschlangen-Extras (nach zuletzt Eingefügtem, n-mal, Stopp nach, Restdauer, auf Position N) | Namida, Oto | mittel | S–M | alle | neu |
| Gesten: Long-Press 2×, Wischen überall, Wischen nach oben → Queue | Namida, Oto | mittel | S | Android/iPad | neu |
| Automatiken: Stille überspringen, Pause bei Lautstärke 0/Stummschaltung, Start bei BT/Headset, Fehler-Autoskip | Metrolist, Namida, Echo Music | mittel | S | Android (teils iPad) | neu |
| Audio-Pipeline-/Signalweg-Dialog mit Bit-Perfect-Urteil | Obsidian, Namida | mittel | S | Android/Desktop | teilweise |
| Waveform-Seekbar + zeitgestempelte YouTube-Kommentare | SimpMusic | mittel | M | alle | neu |
| Lautstärke-Boost über 100 % | Oto (Reviews) | mittel | S | alle | neu |
| Exponentielle Lautstärke, Feinregelung per Mausrad | Pear Desktop | mittel | S | Desktop | neu |
| Sanfter Wecker | Levyra | niedrig | S | Android | neu |
| Standby-/Nachttisch-Layout (Lyrics, Uhr, Wetter, Cover) | Lyric Glow | mittel | M–L | alle | neu |
| Quick-Settings-Kacheln (Shuffle, Fortsetzen, Musikerkennung) | PixelPlayer, Metrolist | mittel | S | Android | neu |
| 8D-Audio mit Kopfmodell, 16/32 Bänder, Surround | SimpMusic, Oto | niedrig | M | alle | teilweise |

### Lyrics
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Wählbare Wort-Animationsstile (Apple, Fade/Wipe, Bounce, Glow, Pop) + geschätztes Wort-Timing bei Zeilen-Lyrics | Metrolist, PixelPlayer, Lyric Glow | hoch | M | alle | teilweise |
| Silben-Glow, der sauber abklingt | Obsidian | hoch | M | alle | neu |
| AMLL-TTML-DB als Quelle (silbengenau, CC0) | AMLL, Lyrimuse | hoch | S | alle | neu (prüfen) |
| Romanisierung pro Zeile (Sprache je Zeile, Furigana, Jyutping) | Lyrimuse | hoch | M | alle | teilweise |
| Lyrics auf dem Sperrbildschirm/AOD | Lyric Glow | hoch | M | Android | neu |
| Schwebendes Lyrics-Fenster (Android-Overlay, Desktop „always on top“) | Lyric Glow, AirLyrics, Namida, Metrolist, SimpMusic | hoch | M | Android/Desktop | neu |
| Lyrics-Editor (Text, Zeilen- und Wortzeiten, Sänger) | Metrolist, Oto, Namida | mittel | M | alle | teilweise |
| Lyrics auf Musikvideo-Fassung umrechnen | Metrolist | mittel | M | Android/iPad | neu |
| Interludien-Punkte im Takt des Songs | Obsidian | mittel | S–M | Android/iPad | teilweise |
| Quellen-Pill mit „SYNC“-Badge und Schnellwechsel | Obsidian | mittel | S | Android/iPad | teilweise |
| Sofort laden, nach bekannter Dauer prüfen und tauschen; Fassung über exakte Länge wählen | Obsidian, Limusic | mittel | S | Android/iPad | teilweise |
| Ordner für eigene .lrc/.elrc-Dateien mit Vorrang | Lyric Glow | mittel | S | alle | neu |
| Lyrics in Benachrichtigung/Widget/Statusleiste | Lyric Glow, Namida | mittel | S–M | Android | teilweise |
| Lyrics an SimpMusic zurückgeben bzw. Crowd-Lyrics (Upload, Abstimmen, Übersetzungen) | SimpMusic, Limusic | mittel | M | alle | teilweise |
| Lokale Spracherkennung: KI-Übersetzung nur bei Fremdsprache, Schrift-Präferenz | Metrolist, Lyric Glow | mittel | S–M | alle | teilweise |
| Lyrics-Begleitmodus für fremde Player (Notification-Listener/MPRIS) | Lyric Glow | mittel | M | Android/Desktop | neu |
| Kontrast-Scrim nach Coverhelligkeit | Metrolist | niedrig | S | alle | teilweise |

### Bibliothek
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Library-Sync zwischen eigenen Geräten im LAN, ohne Server | SimpMusic, Namida | hoch | L | alle | neu |
| Verlauf-Import (Last.fm, Spotify Extended History, ListenBrainz, YouTube Takeout) | Namida | hoch | M | Android/iPad | teilweise |
| Smart Playlists mit Regel-Engine | Namida | hoch | L | alle | neu |
| „Most Played“ für frei verschiebbare Zeiträume | Namida | mittel | M | alle | teilweise |
| Hörprofil: Heatmap übers Jahr, Streaks, „An diesem Tag“ | Lyrimuse | mittel | M | alle | teilweise |
| Mehr Importe (Apple Music, Deezer, Tidal, Backups fremder Clients, Spotify mit Prüfschritt), geplante Backups, ListenBrainz | Metrolist, Obsidian, ytm-rs | mittel | M | alle | teilweise |
| Audio-Lesezeichen für lange Mixe/Sets | PixelPlayer, Namida | mittel | S–M | alle | neu |
| Eigene Playlist-Cover, M3U-Import/Export | Oto | niedrig | S | alle | neu |
| Teilen per song.link (Link für alle Dienste) | Echo Music | niedrig | S | alle | neu |
| Mehrere Konten gleichzeitig | Limusic | niedrig | M | alle | neu |

### Entdecken/Empfehlungen
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Radio ohne Wiederholungen | Metrolist | hoch | S | alle | neu |
| Offline-Generatoren aus dem Verlauf (Lost Memories, Tageszeit-Mix, Ähnlich, Underrated) | Namida | hoch | M | alle | neu |
| Offline-Mix-Composer aus Freitext, ohne LLM | PixelPlayer | hoch | M–L | alle | teilweise |
| Inhaltsfilter (KI-Musik, Sperrliste, nur SFW/explizit) | Metrolist | mittel | S | alle | neu |
| Radio-Builder, Replay Mix, Dislike an YouTube Music | SimpMusic | mittel | M | alle | neu |
| Startseite anpinnen/umsortieren, Speed Dial mit Würfel | Oto, Metrolist | mittel | S–M | alle | neu |
| Transliterations-Suche | Obsidian | niedrig | M | alle | neu |

### Design/Animationen
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Animierter Cover-Hintergrund (rotierende, unscharfe Cover; „Editorial Blur“) mit optionalem Bass-Puls | SimpMusic, Oto, ytm-rs | hoch | S–M | alle | teilweise |
| Visualizer/audio-reaktive Effekte aus echten Pegeln (FFT in der Audiokette) | Namida, Lyric Glow | mittel | M | alle | neu |
| Wählbare Songwechsel-Animation | Obsidian | mittel | M | Android/iPad | neu |
| Motion-Tokens: Text mit Blur einblenden, „Squish“ beim Tippen | Obsidian | mittel | S–M | alle | teilweise |
| M3-Expressive-Formen, Morph bei Play/Pause, Cover-Collage | PixelPlayer | mittel | M | Android/iPad | teilweise |
| Expressive Scrollleiste mit Label | PixelPlayer | mittel | S–M | Android/iPad | neu |
| Atmosphärische Lyrics-Szenen (Regen, Glühwürmchen, Aurora) | Obsidian, Namida | niedrig | M | alle | neu |
| Text-Verlauf über die ganze Lyrics-Zeile | Lyric Glow | niedrig | S | alle | teilweise |
| Themes, die die ganze App umgestalten | ytm-rs | mittel | L | Desktop | neu |
| Cover nach Gesichtern zuschneiden | Levyra | niedrig | S | alle | neu |

### Desktop
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Basis-Stack: Compose Desktop + libmpv (JNA) oder eigener FFmpeg-Decoder mit PipeWire (Optionen siehe Freie Suche) | SimpMusic, Metrolist, Levyra, Spotube | hoch | L | Desktop | neu |
| MPRIS, Tray mit Mini-Player, eine Instanz, Deep-Links | SimpMusic, Namida, Metrolist | hoch | M | Desktop | neu |
| Mini-Player-Fenster „always on top“, Layout nach Breite, mit Lyrics-Zeile | SimpMusic, Metrolist | hoch | M | Desktop | neu |
| `theme.conf`/Matugen-Farben live übernehmen | ytm-rs, Limusic | hoch | S | Desktop | neu |
| Lokaler API-Server (REST/WebSocket) zur Fernsteuerung | Pear Desktop | hoch | M | Desktop | neu |
| URL-Schema + Browser-Erweiterung, Skripting per D-Bus/CLI | Kaset | mittel | S | Desktop | neu |
| Frame-Governor (ohne Fokus FPS-Deckel, minimiert keine Animationen) | SimpMusic | mittel | S–M | Desktop | neu |
| Paketierung AppImage/Flatpak (Portale), AUR | Metrolist, SimpMusic, Namida | mittel | M | Desktop | neu |
| Globale Hotkeys, Now-Playing-Webhooks | Namida, Metrolist | niedrig | S | Desktop | neu |

### Technik
| Idee | Quellen | Nutzen | Aufwand | Plattform | Status |
|---|---|---|---|---|---|
| Device Connect: Wiedergabe zwischen eigenen Geräten übergeben (mDNS, Pairing, Verschlüsselung), Desktop-Login über das Handy | Metrolist, Echo Music | hoch | L | alle | neu |
| Akku: Ruhe-Rendering im Pausezustand, Audio-Offload mit Rückfall | PixelPlayer | hoch | S–M | Android | neu (prüfen) |
| Selbstheilende Wiedergabe (Stream hängt, Netzwechsel, Kaltstart → gleiche Stelle) | Spool | hoch | M | alle | teilweise |
| App Intents / Kurzbefehle | Spool | mittel | M | iPad | neu |
| Rechte-Manifest für Lyrics-Module | Orpheon | mittel | M | alle | teilweise |
| Weitere Quellen als Provider-Module (Navidrome, Jellyfin) | Sonora, Namida | mittel | L | alle | neu |
| Eingebauter Leistungsrekorder (Stalls, Ladezeiten, teilbarer Bericht) | PixelPlayer | mittel | M | Android/iPad | teilweise |
| In-App-Update mit Installation per Tippen | Oto | mittel | S | Android | teilweise |
| FFmpeg-Decoder für lokale Dateien (AC3, DTS, ALAC) | Oto | niedrig | M | Android | teilweise |

---

## 3. Top 10

Die Auswahl wiegt den Nutzen im Alltag gegen den Aufwand ab und bevorzugt, was zu Resonas
Schwerpunkt passt: Lyrics, Klang, mehrere Geräte.

1. **Wählbare Wort-Animationsstile mit geschätztem Wort-Timing und abklingendem Silben-Glow**
   (Metrolist, PixelPlayer, Lyric Glow, Obsidian). Lyrics sind Resonas stärkster Bereich,
   aber Wort-Sync gibt es nur bei Quellen mit Wortzeiten. Mit geschätzten Wortzeiten bekommt
   jeder synchronisierte Song einen Karaoke-Effekt, mehrere Stile machen den Unterschied
   sichtbar. Aufwand M.
2. **Radio ohne Wiederholungen** (Metrolist). Kleiner Eingriff mit großer Wirkung im
   Alltag: Endlos-Radio, das nicht dieselben 30 Songs dreht. Aufwand S.
3. **AutoEq-Profile für den EQ pro Gerät** (Oto, Metrolist, SimpMusic). Baut direkt auf
   dem EQ pro Ausgabegerät aus Runde 12 auf: Kopfhörer verbinden, Modell erkennen, Korrektur
   an. Die AutoEq-Daten stehen unter MIT-Lizenz (vor dem Einbau prüfen). Aufwand M.
4. **Lyrics auf dem Sperrbildschirm und schwebende Lyrics** (Lyric Glow; Desktop-Variante
   bei SimpMusic, Metrolist, Namida). Lyrics ohne Entsperren bzw. über anderen Apps; auf dem
   Desktop wird daraus das Mini-Lyrics-Fenster. Aufwand M.
5. **Animierter Cover-Hintergrund mit optionalem Bass-Puls** (SimpMusic, Oto). Viele Songs
   haben kein Canvas-Video. Rotierende, unscharfe Cover sind ein günstiger und schöner
   Ersatz und passen zum Glas-Look. Aufwand S–M.
6. **Offline-Generatoren aus dem Verlauf** (Namida) plus **Verlauf-Import** (Namida).
   Mixe wie „Vor einem Jahr“, „Um diese Uhrzeit“ und „Underrated“ brauchen weder LLM noch
   API-Schlüssel und ergänzen die KI-Mixe. Der Import füllt den Verlauf ab dem ersten Tag
   (Last.fm, Spotify, YouTube Takeout). Aufwand M.
7. **Linux-Desktop auf Compose Desktop + libmpv** (SimpMusic, Levyra; Metrolist als
   Alternative mit eigenem FFmpeg-Decoder; Stack-Vergleich unter „Freie Suche“). libmpv kennt Resona schon vom iPad, Crossfade-Filter und
   Tempo/Tonhöhe ließen sich übertragen. Für Android-Code und -UI wäre Kotlin/Compose
   naheliegend. Dazu MPRIS, Tray, Mini-Player-Fenster und `theme.conf`/Matugen-Farben als Pflicht.
   Aufwand L.
8. **Library-Sync zwischen den eigenen Geräten im LAN** (SimpMusic; Namida). Mit Android,
   iPad und bald Desktop gibt es drei Bibliotheken. Ein serverloser Abgleich per QR-Kopplung
   hält Likes, Playlists und Verlauf zusammen. Grundlage für späteres Device Connect.
   Aufwand L.
9. **Lyrics-Editor** (Metrolist, Oto, Namida). Ergänzt den Selbst-Sync und die KI-Sync:
   Tippfehler, falsche Zeilen und einzelne Wortzeiten lassen sich korrigieren. Die
   Änderungen bleiben auch nach einem Quellenwechsel erhalten. Aufwand M.
10. **AMLL-TTML-DB als weitere Lyrics-Quelle** (AMLL, Lyrimuse). Handgepflegte,
    silbengenaue Lyrics unter CC0, also ohne Lizenzrisiko. Mehr Songs mit echtem Wort-Sync
    stärken Punkt 1 direkt. Vorher prüfen, ob die vorhandene Better-Lyrics-Quelle sie schon
    abdeckt. Aufwand S.

Knapp dahinter:
- Warteschlangen-Extras und Gesten („Stopp nach diesem Song“, Restdauer, „auf Position N“,
  Wischen im ganzen Player, Long-Press für 2×), jede Aufwand S.
- Romanisierung pro Zeile statt pro Song.
- Karaoke durch lokale Gesangsentfernung.
- Akku-Ruhe-Rendering auf Android, vorher messen.
- Casting ohne Google-Dienste.
- Smart Playlists mit Regeln.
- Fade bei Pause/Fortsetzen.
- Inhaltsfilter für KI-Musik.

---

## 4. Lyrics-Effekte

Nur beschrieben, nichts nachgebaut. Keine echten Songtexte; wo ein Beispiel nötig ist, steht
ein erfundener Platzhalter.

### Lyric Glow
Quellen: Store-Beschreibung, FAQ und die animierte Demo auf https://www.lyricglow.com/,
dazu der Beebom-Test (Links oben).
- **Zeilen:** Inaktive Zeilen sind klein, weiß und etwa 40 % deckend. Die aktive Zeile ist
  deutlich größer, sehr fett (Gewicht ~800) und etwas enger gesetzt. Beim Wechsel blenden die
  Farben weich über, die Liste scrollt mit. Antippen einer Zeile springt an diese Stelle.
- **Wort für Wort:** Jedes Wort geht nacheinander von gedimmt auf volle Helligkeit.
  - **„Colour Fade“:** Die Zeile füllt sich zeichengenau mit einer weichen, gefederten
    Füllkante.
  - **Weitere Stile:** Bounce, Wipe, Glow, Pulse und Wave. „Glow“ ist nur einer davon,
    standardmäßig wird ohne Leuchten gezeichnet.
  - **Nur Zeilen-Timing:** Die Wortzeiten werden aus der Zeilendauer geschätzt.
- **Farben:** Ein Verlauf mit mehreren Stopps liegt über der ganzen Zeile, jedes Wort zeigt
  seinen Ausschnitt; so wirkt die Zeile wie ein durchgehender Verlauf. Akzentfarbe für Uhr,
  Seekbar und Visualizer ist der mittlere Stopp. Dazu 14 Presets (z. B. Sunset, Synthwave,
  Aurora) und Farben aus dem Cover.
- **Hintergrund:** echtes Schwarz (AOD) oder das Cover leicht unscharf. Für OLED gibt es
  Dimmen und Pixel-Shift.
- **Visualizer:** unten, 10–50 % der Höhe.
  - **Stile:** Bars (oben transparent), Mirror, Wave (geglättete Kurve aus 14 Punkten),
    Dots (LED-Matrix), Radial (rotierender Ring), Spectrum (Linien mit leuchtenden
    Spitzen).
  - **„Ambient“-Modus:** simuliert die Pegel ohne Audio aus Zufall plus einem „Kick“ bei
    jeder neuen Zeile; schwillt beim Singen an, blendet in Stille aus.
  - **„Accurate“-Modus:** nutzt das Mikrofon.
- **Uhr (Wear OS):** Die Zeile wird in maximaler Größe auf höchstens 2 Reihen in den Kreis
  eingepasst, sonst auf zeitgesteuerte Seiten verteilt, bevorzugt an Satzzeichen.
- **Wo:** über dem Sperrbildschirm, als schwebende Blase, in der Benachrichtigung, im
  Widget.

### Obsidian Music
Quellen: Screenshot https://github.com/Varun7009/Obsidian-Music/blob/main/Preview/Lyrics.jpg
und die Release-Texte (https://github.com/Varun7009/Obsidian-Music/releases). Es gibt
weder Quellcode noch Video, technische Angaben stammen aus den Release-Texten.
- **Layout:** Vollbild, linksbündig, sehr große, fette Sans-Serif. Runde Glas-Buttons oben
  (Schließen, Übersetzen), kleines Cover oben rechts, Glas-Pill mit Quelle und „SYNC“ unten.
- **Hintergrund:** weicher, mehrstufiger Verlauf aus den Coverfarben, wie ein
  Mesh-Gradient.
- **Aktive Zeile:** reines Weiß, gestochen scharf, minimal größer (geschätzt 2–3 %). Die
  Füllung läuft wortweise: gesungene Wörter weiß, kommende Wörter derselben Zeile
  halbtransparent cremegrau.
- **Andere Zeilen:** vergangene grau und leicht unscharf. Kommende werden mit dem Abstand
  zunehmend blasser und unschärfer, bis sie im Verlauf verschwinden; ähnlich wie Resonas
  Tiefen-Blur.
- **Silben-Glow:** Gesungene Buchstaben leuchten kurz auf und gehen dann sauber in ruhiges
  Weiß über, ohne Nachglühen. Die Animation endet mit dem Ende der Stimme und läuft nicht
  in die nächste Zeile.
- **Zeilenwechsel:** gedämpftes Scrollen ohne Überschwingen (ein früheres „Bounce“ wurde
  entfernt). Hintergrund-Vokale stehen als kleinere Nebenzeilen da, Antippen springt.
- **Interludien:** drei Punkte, jeder auf das Songtempo getaktet und weiß aufleuchtend. Das
  ist der einzige belegte Bezug zum Takt; eine Reaktion auf Pegel oder FFT ist nicht
  beschrieben.
- **„Obsidian Style“:** zweiter Stil mit animiertem Regen und Glow im Hintergrund, laut Text
  „reagiert“ er auf die Musik (ob wirklich audio-reaktiv, ist offen).
- **Laden:** Shimmer-Skelett.
- **Canvas → Lyrics:** Das laufende Canvas-Video wird beim Öffnen stufenlos unscharf
  (GPU-Blur per RenderEffect). Animierte Werte werden nur in der Zeichenphase gelesen
  (`graphicsLayer`), so wird nichts neu komponiert. Feder: Steifigkeit 600, Dämpfung 0,98,
  also praktisch ohne Überschwingen. Lyrics und Punkte laufen auch über ein Crossfade
  weiter.
- **Technik laut README:** Jetpack Compose, „Liquid Glass“- und „adaptive lensing“-Shader.
  Vermutlich AGSL-RuntimeShader mit einem einfacheren Blur als Rückfall für ältere
  Android-Versionen; belegt ist das nicht.

### Was Resona davon schon hat
- Tiefen-Blur nach Abstand, Feder beim Zeilenwechsel, Wort-Sync bei Quellen mit Wortzeiten,
  Interludien-Punkte, Hintergrundgesang aus TTML, Farbverlauf und Canvas, Glas-Pill im
  Player.
- **Neu wären:** abklingender Silben-Glow, wählbare Wort-Stile, geschätztes Wort-Timing,
  Punkte im Takt, Text-Verlauf über die Zeile, Visualizer, atmosphärische Hintergründe und
  Lyrics außerhalb der App (Sperrbildschirm, Overlay, Widget).
