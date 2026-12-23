# Angleichung iPad ↔ Android (Runde 11, Teil C)

Gleiche Datei in beiden Repos (`Resona/docs/angleichung.md`,
`Resona-Android/docs/angleichung.md`). Grundlage: Pixel-Screenshots (v1.0.6 /
wip 1.0.7) und iPad-Simulator-Screenshots des Testlaufs v0.8.15.
Regel: bessere Lösung gewinnt, die andere App wird angepasst. Formfaktor-
Unterschiede (iPad-Seitenleiste statt Tab-Leiste, Seitenpanels statt Sheets)
bleiben bewusst.

| Element | Gewinner | Begründung | erledigt |
|---|---|---|---|
| App-Logo im Kopf/Rail | iPad (Resona-Glyph) | ArchiveTune-Zeichen auf Android war ein Überbleibsel | ja – Android v1.0.7 |
| Navigation | beide | Tab-Leiste (Telefon) / Seitenleiste (iPad) je nach Formfaktor | – |
| Chips-Zeile Startseite | gleich | beide YouTube-Music-Chips | ja |
| Quick-Picks-Hero-Karussell | gleich | beide | ja |
| Featured-Playlist-Karten | gleich | iPad seit v0.8.12, Android nativ | ja |
| Gestaffelte Genre-Kacheln | gleich | iPad seit v0.8.12 (nach ArchiveTune), Android nativ | ja |
| Grüner „…“-Schnellaktionsknopf (Musikerkennung, Together, Shuffle) | Android | einziger Zugang zur Musikerkennung; iPad hat keine Musikerkennung | Android bleibt; iPad: Musikerkennung über die Suchleiste (wip) |
| Bibliothek-Kacheln | iPad-Namen | „Lieblingssongs“ statt „Songs, die ich mag“ | ja – Android |
| „Was ist neu“ | iPad-Begriffe | Android war auf Deutsch unübersetzt; jetzt „Neu in Resona“, Neu/Verbessert/Behoben | ja – Android |
| Player Standard-Stil | gleich | Android-Player (ArchiveTune V-Design) und iPad sehen schon gleich aus: Cover, Titel + Teilen/Like/…, Wellen-Fortschritt, Pillen-Steuerung, Warteschlange/Sleep/Songtext unten | ja |
| Player Editorial/Immersiv | gleich | Android hat beide aus ArchiveTune 15 (V10 Editorial, Immersive Player), das iPad seit v0.8.12 nachgebaut; iPad-Immersiv jetzt mit einblendbarer Steuerung wie Android | ja |
| Codec-Zeile | iPad | „Opus · WEBM • kbps • kHz • MB“ ist genauer als Androids „WEBM • kbps • MB“ | ja – Android (alle drei Player-Designs) |
| Mini-Player | gleich | Cover, Titel/Künstler, Zurück/Play/Weiter | ja |
| Lyrics-Ansicht | gleich | Kopf mit Cover, ✕ und …, Fortschritt + Steuerung unten | ja |
| Warteschlange | gleich | beide mit Empfehlungs-Chips, Sperren, Auswahl | ja |
| App-Icon-Auswahl | gleich | Einstellungen › Aussehen › App-Icon: 27 eigene Icons in drei Gruppen plus die 15 ArchiveTune-Community-Icons (auf beiden Geräten) (Resona-Logo-Farben, Noten, Themen nach Ideen aus dem ArchiveTune Icon Pack); gemeinsame Quelle `scripts/app-icons/generate.js` (iPad) → Android `ResonaIcons/`. iPad: alternative Icons (iOS zeigt beim Wechsel einen Systemhinweis), Android: Launcher-Aliasse | Branch claude/project-thread-n0xv3i |
| Einstellungen | iPad-Gruppierung | Konto/Verlauf · Aussehen/Wiedergabe/Canvas/Songtext/Inhalt · Integration/Equalizer/Speicher/Über – Android hat dieselbe Reihenfolge plus eigene Unterseiten (Android Auto, Module, Sicherung …) | ja (geprüft) |
| Glas-Look (Mini-Player, Leisten, Sheets, Player) | iPad | Teil D2 | ja (Android v1.0.8) |
| KI-Sync/-Kalibrierung | iPad | Teil D1 | ja (Android v1.0.9) |
| Lautsprecher-Auswahl (Runde 12) | gleich | Knopf in der unteren Player-Leiste zwischen Sleep-Timer und Songtext; Sheet „Lautsprecher“: aktuelle Ausgabe „Verbunden“, „Ausgabe wählen“ (System-Liste), neue Bluetooth-Geräte (iPad: Hinweis + „Einstellungen öffnen“, Android: „In der Nähe suchen“, koppeln, verbinden); externe Ausgabe mit Icon + Name in Player und Mini-Player | ja (wip, Gerät folgt) |
| Wiedergabefehler (Runde 12) | gleich | Client-Kette wie Android plus WEB/MWEB, Client 10 min je Song gesperrt, abgelaufene URLs neu holen, Banner mit „Erneut versuchen“ (vergisst Sperren), gleiche Texte, Fehlerprotokoll unter Über → „Fehlerprotokoll teilen“ auf beiden | ja (iPad v0.8.19, Android v1.0.14) |
| Downloads als Dateien, „Nur Downloads“, PS5-Stick (Runde 12) | Android | iOS hat keinen frei sichtbaren Musikordner; PS5-Stick aufs iPad mit gleicher Struktur, gleichem Manifest und Formatversion (Stick per Dokumentauswahl, manueller Abgleich); beide mit Hinweis „Die PS5 zeigt bei USB-Musik keine Cover an.“ (PS5-Test 15.11.) | ja (Android v1.0.15, iPad freigegeben) |
| KI-Sync mit bekannten Lyrics (Runde 12) | Android (CTC) | CTC-Alignment (wav2vec2-base-960h int8, ONNX Runtime) ist Standard, wenn die Lyrics bekannt und lateinisch sind; Whisper für „Lyrics aus Audio“, nicht-lateinische Lyrics und als Fallback; gleiche synthetische Tests inkl. deutscher Platzhaltertexte | ja (iPad wip) |
| EQ pro Ausgabegerät (Runde 12) | gleich | EQ wird je Ausgabe gemerkt (Gerätelautsprecher, Bluetooth-/USB-/AirPlay-Name) und beim Wechsel umgeschaltet, Hinweis „EQ: <Preset> für <Gerät>“; oben im EQ-Bildschirm „Gilt für: <Gerät>“, Schalter „Für alle Geräte gleich“, „Standard-EQ verwenden“; unbekannte Geräte nutzen den Standard-EQ; gleiche Regeln und Unit-Tests. Gespeichert wird je Plattform der ganze EQ-Zustand (iPad: an/aus, Preset, 10 Bänder; Android zusätzlich Ausgangsverstärkung, Bass-Boost, Virtualizer) | wip |

## Theming (Ergänzung)

| Element | Gewinner | Ergebnis / Begründung | erledigt |
|---|---|---|---|
| Schriftfamilie | gleich (Poppins) | beide Poppins; Android hatte nur einen Schnitt (Medium/Bold künstlich) → jetzt dieselben vier Schnitte wie das iPad (Regular/Medium/SemiBold/Bold, OFL) | ja – Android |
| Typo-Skala (Display/Headline/Title/Body/Label) | gleich | zentral definiert auf beiden (iPad `M3TypeStyle.spec`, Android `Type.kt` → `MaterialTheme.typography`), identische Werte: Größe, Zeilenhöhe, Gewicht, Laufweite (M3-Grundskala) | ja (geprüft) |
| Lyrics-Schrift | iPad (Systemschrift fett) | iPad nutzt SF Pro; Android lieferte SF Pro als Datei mit (Lizenz verbietet das außerhalb von Apple) → Android-Systemschrift fett | ja – Android |
| Akzent aus dem Cover, Hell/Dunkel | gleich | beide leiten das Farbschema dynamisch aus dem Cover ab (M3 tonal) | ja (geprüft auf Screenshots) |
| AMOLED/Schwarz | gleich | beide „Reines Schwarz“: Hintergrund und Flächen schwarz (iPad: Darstellung → „Pure black“, `M3Scheme.generate(pureBlack:)`) | ja (geprüft im Code) |
| Eckenradien | gleich | beide M3-Formen (extraLarge 28, large 16, medium 12) | ja (geprüft) |
| Icons | je Plattform | iPad: SF Symbols, Android: Material Symbols – SF Symbols dürfen auf Android nicht verwendet werden; beide outlined, ähnliche Strichstärke | bewusst so |
| Dialoge / Bottom-Sheets | iPad (Glas) | Android: Glas-Tönung der gemeinsamen Komponente; Fenster-Blur hinter Menü-Sheets und Dialogen ab Android 12 (sonst fast deckend). Einzelne Upstream-Dialoge mit eigenem `AlertDialog` noch M3-Container | teilweise (wip, Gerät folgt) |
| Systemleisten | gleich | beide randlos, Inhalte unter Status-/Navigationsleiste | ja (geprüft) |
| Miniplayer / Navigationsleiste | iPad (Glas) | Android: eine gemeinsame `ResonaGlassBackground` mit den iPad-Werten (Tönung 50 % Cover bei 0,62, Sättigung 1,4, Rand 1 dp weiß 0,12, Blur 28 dp, kein Rauschen) | ja (wip, Gerät folgt) |
| Songtext-Pille im Player | iPad („Songtext“) | Android hieß sie „Text“ | ja (wip) |
| Songtext-Tiefe (Enhanced-Modus, Android-Standard) | je Plattform | Zeilenwechsel als eine Feder (Dämpfung 0,78, Response 0,5 s) ist gleich. Blur nach Abstand nur auf dem iPad: auf Android früher 66–100 % Janky; neu gemessen (15.11., Blur der Bibliothek, Inhalt darunter ausgeblendet, laufender Song) 0–0,32 % → bis 0,5 % ok (Emil): Android mit Blur als Standard (iPad: Blur fest an). Seit Runde 13 ist ArchiveTunes eigener Schalter „Zeilen-Unschärfe“ der einzige (gilt in allen Lyrics-Modi), Resonas „Lyrics-Unschärfe“ ist darin aufgegangen | ja (Android v1.0.15, Runde 13) |
| Queue: gezogene Zeile | gleich | undurchsichtig in Panel-Farbe, abgerundet, leichter Schatten, Panel-Breite, Lücke öffnet sich | ja (wip) |
| Queue: Griff-Seite | je Plattform | iPad rechts (iOS-Konvention), Android links (Upstream-Layout) | bewusst so |
| Queue: aktuelle Zeile | gleich | Text in der zum Container passenden Farbe (Android war bei S/W-Covern weiß auf hellgrau) | ja (wip) |
| KI-Sync / Kalibrierung | iPad | Android mit whisper.cpp, gleicher Ablauf und gleiche Texte; auf dem Pixel 0,77-fache Songlänge | ja |
| Wiedergabe unter Android 18 (Audio-Fokus-Härtung) | – | nur Android: Fokus erst nach dem Vordergrunddienst, Ablehnung durch die Härtung pausiert nicht mehr (Runde 13); iPad nutzt AVAudioSession, nicht betroffen | ja (Runde 13) |
| KI-Mixe in der Bibliothek (Runde 13) | gleich | iPad hat sie jetzt auch: Karte „KI-Mixe“ in der Bibliothek, bis zu fünf Mixe aus dem zuletzt Gehörten, gespeichert als eigene Playlists. Gleicher Parser auf beiden (JSON-Modus mit Rückfall, Codeblöcke, `<think>`, abgeschnittene Antworten, andere Schlüssel, Textliste), gleiche 8 Testfälle mit erfundenen Namen, 180 s Zeitlimit, Fehlermeldungen ohne Rohtext; ins Log nur Anzahl und Hash | ja (Android v1.0.18, iPad v0.8.26) |
| ArchiveTune 16.1 (Runde 13) | Android | auf Android übernommen (Liste in `docs/progress-runde13.md`); aufs iPad übertragen, was iPadOS erlaubt (Zeilen unten). Nicht übertragen: USB-DAC/libusb (kein direkter USB-Audio-Zugriff), Android Auto, Android-Widgets, Erkennungs-Blase | ja (iPad v0.8.26) |
| Cover-Morph (Runde 13) | gleich | Mini-Player-Cover fliegt beim Öffnen ins Player-Cover und zurück; Player → Lyrics wie bisher als Übergang des Covers in den Lyrics-Kopf | ja (iPad v0.8.26) |
| Lyrics: Sänger-Spuren, LRC.red, YouTube-Music-Sync, Versatz (Runde 13) | gleich | Duett-Zeilen (TTML `ttm:agent`) links/rechts mit Namensblase; LRC.red als weitere Quelle nach Unison; synchronisierte Lyrics von YouTube Music; Versatz pro Song oder global („Gleicher Versatz für alle Songs“) | ja (iPad v0.8.26) |
| Crossfade-Stil (Runde 13) | gleich | Weich, Anstieg (Tiefpass), Filter (Bässe raus), Band (bremst wie ein Tonband); Kurven aus ArchiveTunes Smart Mix, iPad über mpv-Filter | ja (iPad v0.8.26) |
| Tempo/Tonhöhe, Sleep-Timer-Drehregler (Runde 13) | gleich | Sheet mit Reglern und Voreinstellungen (Slowed, Daycore, Sped up, Nightcore …); Sleep-Timer als Drehregler | ja (iPad v0.8.26) |
| EQ-Kurve, Speicher- und Download-Übersicht (Runde 13) | gleich | EQ als glatte Frequenzkurve durch die Bänder; Speicher: Gesamtbelegung, gestapelter Balken nach Kategorie, freier Platz; Downloads: Anzahl und Größe, Sortierung (Datum, Name, Größe), Tabs Geladen/Läuft, Gesamtfortschritt in MB, „Alle abbrechen“ | ja (iPad v0.8.26) |
| Sperrbildschirm-Tasten (Runde 13) | je Plattform | Android: Medien-Benachrichtigung frei belegbar; iPad: so weit iOS es zulässt, Vor/Zurück oder 15 s zurück/vor, Like-Taste an/aus | ja (iPad v0.8.26) |
| Lyrics-Quelle AMLL-TTML-DB (Runde 15) | gleich | eigener Anbieter auf beiden (Better Lyrics deckt AMLL nicht ab), gleiche Zuordnungsregeln und Testfälle, Rangfolge silbengenau > Wort > Zeile > Text, AMLL vorn in der Anbieterliste, abschaltbar; Index offline gespeichert | ja (Android v1.0.19, iPad v0.8.27) |
| Wort-Animationen + geschätztes Wort-Timing (Runde 15) | gleich | gleicher Schätzer (Silben, Pausen, 0,28 s/Silbe, 92 % der Lücke) und gleiche Testfälle; Stile Füllen/Glow/Bounce/Wave/Aus, Standard Füllen; „geschätzt“ im Lyrics-Menü. Android zeichnet über den kopierten Accompanist-Renderer, das iPad über den eigenen | ja (Android v1.0.20, iPad v0.8.28) |
| Lyrics-Editor (Runde 15) | gleich | Text/Zeilen bearbeiten, Zeilen- und Wortzeiten tippen, ±10 ms, Rückgängig, LRC/TTML Import/Export; eigene Version rangiert über allen Anbietern, Original wiederherstellbar; gleiches Modell und gleiche Tests | ja (Android v1.0.20, iPad v0.8.29) |
| Radio ohne Wiederholungen (Runde 15) | gleich | überspringt Songs der letzten 3 h / letzten 50, Startsongs wechseln sich ab, lädt nach statt zu wiederholen | ja (Android v1.0.20, iPad v0.8.30) |
| Cover animiert + Bass-Puls (Runde 15) | gleich, Technik je Plattform | gleiches Bild (96-px-Blur, drei drehende Ebenen); Bass: Android Tiefpass im eigenen Audio-Prozessor, iPad zweite stumme mpv-Instanz (MPVKit ohne passende Filter); nie Mikrofon | ja (Android v1.0.20, iPad v0.8.31) |
| Warteschlangen-Extras (Runde 15) | gleich | Nach diesem Song stoppen, Restzeit, An Position einfügen, Wischen im Player, Weiter halten = 2×, sanftes Pausieren (200 ms) | ja (Android v1.0.20, iPad v0.8.32) |
| Bass-Puls im Takt + Lyrics-Verlauf verdeckt still (Runde 16) | gleich | Android misst die Verzögerung Prozessor → Lautsprecher gegen die Player-Position (Media3 `positionOffsetUs`), statt 250 ms anzunehmen; iPad liest seit Runde 15 an der Mediaposition. Android: Player-Verlauf steht still, solange der Lyrics-Bildschirm ihn ganz verdeckt | ja (Android v1.0.21) |
| AutoEq-Kopfhörerprofile (Runde 16) | gleich, Technik je Plattform | 6033 parametrische Profile im Bundle + Online-Suche, Frage beim Verbinden (unscharfer Modellvergleich), Teil des EQ pro Gerät, Stärke 0–100 %, Preamp gegen Übersteuern. Android: eigener Biquad-Prozessor; iPad: mpv `firequalizer` | ja (Android v1.0.22, iPad v0.8.34) |
| Lyrics-✕/⋯ unsichtbar = deaktiviert (Runde 16) | iPad | Unsichtbare Ecken-Knöpfe der Lyrics sind deaktiviert und für VoiceOver ausgeblendet (Android zeigt keine unsichtbaren Knöpfe) | iPad v0.8.33 |
| Lyrics außerhalb der App (Runde 16) | je Plattform | Android: Sperrbildschirm-Ansicht (Zeile, Wort-Hervorhebung, Steuerung) + schwebende Leiste über anderen Apps; iPad: Lyrics im Bild-in-Bild. Keine Zeile in der Medien-Benachrichtigung (Android, würde Titel überall ändern); keine Live Activity (iPad, siehe progress-runde16) | ja (Android v1.0.23, iPad v0.8.34) |
| Quellen Mixcloud + SoundCloud (Runde 17) | gleich | gemeinsames Modell (`MusicSource`, Fähigkeiten, Media-IDs `quelle:schlüssel`), Kotlin-Modul `:sources` / Swift `Resona/Sources`, gleiche Parser-Tests | Branch claude/project-thread-go5hd0 |
| Mixcloud-Wiedergabe (Runde 17) | gleich, Technik je Plattform | eigene Player statt Widget: Android ExoPlayer (5-MB-Bereiche), iPad mpv; Fehlermeldung + „Im Mixcloud-Player abspielen“ als Ausweg | Branch |
| Quellen-Badge (Runde 17) | gleich | kleine Pille in Untertitel-Größe neben Titel/Dauer in Listen, Warteschlange, Mini-Player, Player (Tippen öffnet die Seite der Quelle); Mixcloud: Wolke + Name, SoundCloud: offizielle Cloudmark; YouTube ohne Badge; Sperrbildschirm „via Mixcloud/SoundCloud“ | Branch |
| Mix-Tracklist (Runde 17) | gleich | aktueller Track unter dem Künstler, Tracklist-Sheet (Tippen springt, Lupe sucht auf YouTube Music), Sperrbildschirm/Lyrics-Leiste zeigen den aktuellen Track | Branch |
| Such-Tabs Alle / YouTube Music / SoundCloud / Mixcloud (Runde 17) | gleich | „Alle“ = YouTube Music + „Weitere Quellen“, Duplikate zusammengefasst (YouTube bevorzugt) | Branch |
| SoundCloud Go+-Vorschau (Runde 17) | gleich | „Vorschau“-Pille, Hinweis im Player mit „Auf YouTube Music suchen“, im Radio übersprungen | Branch |
| Home-Regal „DJ-Mixe“ (Runde 17) | gleich | beliebte Mixe aus House/Techno/Deep House/Drum & Bass, abschaltbar unter Inhalt | Branch |
| Verlauf vollständig (Runde 18) | gleich | Quelle, Songlänge, „übersprungen“ (vor der Hälfte, max. 10 min), Wiedergaben unter der Schwelle in `listen_skip`; gleiche Regeln und Tests (`ListenRules`) | Branch claude/project-thread-qeq1v5 |
| Mixe aus dem Verlauf (Runde 18) | gleich | „Für dich aus deinem Verlauf“ nach dem ersten Regal: Vor einem Jahr, Um diese Uhrzeit, Unterschätzt, Lange nicht gehört, Deine Dauerbrenner, Entdeckt im <Monat>; gleiche Regeln, Texte, Reihenfolge und Tests (`HistoryMixes`); Android eigener Bildschirm, iPad Sheet | Branch |
| Verlauf-Import (Runde 18) | gleich, Technik je Plattform | Last.fm (Name/Export), Spotify, Google Takeout; gleiche Parser, Zuordnung und Tests; Vorschau, „Nicht zugeordnet“, Rückgängig. Android Vordergrunddienst, iPad solange die App offen ist | Branch |
| Resona Desktop für Linux (Runde 19) | nur Desktop | Compose Multiplatform im Android-Repo (`:desktop`), libmpv + yt-dlp, Suche, Warteschlange, Radio, Verlauf, Verlauf-Mixe, Bibliothek, MPRIS, Tray, Mini-Player; Releases `desktop-v0.x.y` | ja (Desktop v0.1.0–v0.1.2) |
| Heimnetz-Sync (Runde 19) | gleich, Technik je Plattform | jedes Gerät mit jedem: Wiedergaben, Skips, Likes, eigene Playlists; Kopplung per QR/Code, AES-GCM; gleiche Testvektoren (`:sync` / `Trop/Resona/Sync`); Handy/iPad antworten solange die App offen ist | ja (Android v1.0.32, iPad v0.8.41, Desktop v0.1.2) |
| Lossless-Status (22.12.) | gleich | Seite „Lossless-Status“: ganze Bibliothek oder eine Playlist, Filter Alle/Fehlt/Importiert; Einstieg über lokale Musik und das Playlist-Menü; gleiche Abgleich-Regeln und Tests (`LosslessMatching`). Android sucht seit 23.12. bei jedem Öffnen der App nach neuen Dateien (`LocalFilesRefresh`), iPad nicht | Branch claude/project-thread-5joogu |
| Lyrics importierter Songs (22.12.) | gleich | zuerst aus dem Internet (Titel/Künstler), der Text in der Datei nur als Ersatz; Android fragt nach einem Tag erneut, iPad nach 10 Minuten bzw. Neustart | Branch claude/project-thread-5joogu |
| Leuchtende Qualitätsanzeige (22.12.) | gleich | zwischen den Zeiten im Player: „Lossless“, sonst Codec und Bitrate („Opus · 149 kbps“); gleiche Regeln und Tests (`PlayingQuality`); Android blendet sie während „Mixing“ aus | Branch claude/project-thread-5joogu |
| Lossless-Datei statt Stream (22.12.) | gleich | jeder YouTube-Song spielt überall die passende importierte Lossless-Datei (auch Musikvideos, dann ohne Videobild und SponsorBlock); Like, Verlauf, Lyrics und Playlists bleiben am Song; defekte Datei: zurück zum Stream (`LosslessFiles` / `LosslessPlayback`) | Branch claude/project-thread-5joogu |
| PS5-Stick in bester Qualität (22.12.) | gleich | Schalter „Beste Qualität (Lossless)“ beim PS5-Stick, an: importierte FLAC-Dateien kommen unverändert als `.flac` auf den Stick, sonst der Download; ALAC/WAV/AIFF nicht (stehen nicht auf Sonys Liste für USB-Musik). Umschalten tauscht nur die betroffenen Songs. Zweiter Schalter „Bei wenig Platz komprimieren“, an: passt nicht alles als FLAC, kommen die am wenigsten gehörten Songs (Zahl der vollständigen Wiedergaben) komprimiert darauf, nur so viele wie nötig (`StickSpace`, gleiche Tests). Nach dem Abgleich ist alles wirklich geschrieben (fsync); Android: Knopf „Stick auswerfen“ in Einstellungen und Benachrichtigung öffnet die Android-Seite des Sticks (selbst auswerfen dürfen nur System-Apps), iPad: Hinweis zum Abziehen. Desktop kopiert weiter die Downloads |

## Desktop-Spalte (Runde 19, Abschluss)

Stand Desktop-Branch nach `desktop-v0.1.2`. Gemeinsamer Code: die reinen JVM-Module
(`:core`, `:history`, `:sync`, `:sources`, alle `:lyrics:*`) und einzelne reine Dateien aus
`app/` (AutoEq, Wort-Schätzung, Lyrics-Tempo, CTC-Aligner, Dateiplan, MP4-Tags, Most Replayed),
die der Desktop-Build per `syncShared` mitkompiliert.

| Bereich | Android/iPad | Desktop | Lücke / Grund |
|---|---|---|---|
| Lyrics-Anbieter | 14 Anbieter | dieselben 14 (gemeinsame Module), parallel, bester Sync-Grad gewinnt | – |
| Wort-Sync + Animationen | Füllen/Glow/Bounce/Wave | alle vier, Tiefen-Blur, Schriftgröße | – |
| Übersetzung | ja | ja (Zeilenweise unter dem Original) | – |
| Lyrics-Editor + Selbst-Sync | ja | ja (Tippen im Takt, ±0,2 s, eigene Version speichern) | – |
| KI-Sync | CTC (Android NNAPI) / iPad CoreML | CTC über ONNX Runtime (x86_64), Fallback whisper.cpp (`whisper-cli`) | NNAPI gibt es am PC nicht, deshalb eigener ONNX-Pfad |
| Player-Hintergrund | Farbverlauf + Canvas-Video | animierter Farbverlauf aus dem Cover | Spotify-Canvas-Videos nicht am Desktop (kein Video-Pfad im Compose-Player) |
| Cover-Puls | Bass-Puls | Puls aus dem Pegel des ganzen Signals (mpv `astats`) | mpv liefert im Filterpfad nur den Gesamtpegel zuverlässig, kein reines Bassband |
| Crossfade | ja | ja (zwei mpv-Instanzen, gleichmäßige Lautstärke-Kurve) | – |
| Tempo/Tonhöhe | ja | ja (rubberband, sonst Tonhöhe über Tempo) | – |
| Schlaf-Timer | ja | Minuten oder Ende des Songs, sanftes Ausblenden | – |
| Zum Drop springen | ja | ja (YouTube „Most Replayed“) | – |
| Warteschlange | Einfügen an Position, Restzeit | Einfügen an Position, Restzeit/Endzeit, Leeren | – |
| Glas-Look | ja | transparenter Fensterhintergrund (Einstellung), Blur macht Hyprland | ohne Compositor-Blur nur halbtransparent |
| Systemfarben | Material You / – | Caelestia (`~/.local/state/caelestia/scheme.json`) oder Matugen (`~/.cache/matugen/colors.json`), optional | Caelestia-Pfad auf Emils PC noch zu prüfen |
| Mixcloud/SoundCloud | Badge, Tracklisten, „Alle“-Suche | gleich (gemeinsames `:sources`) | Mixcloud-Mixe nicht herunterladbar (wie Android) |
| Lautsprecher-Auswahl | Systemausgabe | PipeWire-Sinks über mpv `audio-device` | – |
| EQ pro Gerät + AutoEq | ja | 10 Bänder, Presets, Vorverstärkung, AutoEq-Vorschlag beim neuen Kopfhörer | – |
| Downloads | App-Speicher | `~/Music/Resona` (XDG-Musikordner), wird offline abgespielt | – |
| PS5-Stick | ja | Stick unter `/run/media/$USER/…`, gleicher Dateiplan | – |
| Verlauf-Import | Google Takeout / Spotify | gleich (gemeinsames `:history`) | – |
| Schwebende Lyrics | schwebende Leiste | Mini-Lyrics-Fenster, immer im Vordergrund, verschiebbar | – |
| Tastenkürzel | – | Leertaste, ←/→ (5 s), Strg+←/→ (Song), ↑/↓ Lautstärke, Strg+F, Strg+L, Strg+D, Strg+M, Medientasten über MPRIS | – |
| Wayland | – | läuft über XWayland | Compose Desktop (Skiko) hat noch kein natives Wayland-Backend; HiDPI über `GDK_SCALE`/Hyprland-Skalierung |
