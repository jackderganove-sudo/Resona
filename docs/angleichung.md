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
| KI-Mixe in der Bibliothek | Android | gibt es nur auf Android (ArchiveTune-Funktion). Antwort wird jetzt robust gelesen (JSON-Modus, Codeblöcke, abgeschnittene Antworten, Textliste), Fehlermeldung ohne Rohtext. iPad: keine KI-Mixe; die KI-Übersetzung zeigt schon klare Fehlermeldungen ohne Rohtext | Android ja; iPad offen (Funktion fehlt) |
| ArchiveTune 16.1 (Runde 13) | Android | neues Player-Design V11, Lyrics mit Sänger-Spuren, Crossfade-Übergänge, neuer Equalizer, Speicher-, Download-, Über- und Onboarding-Seiten neu, USB-DAC Bit-Perfect, LRC.red. Fürs iPad notiert (Liste in `docs/progress-runde13.md` im Android-Repo), noch nicht umgesetzt | offen fürs iPad |
