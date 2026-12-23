# Runde 13 – iPad: KI-Mixe und ArchiveTune 16.1

Android-Seite dieser Runde (ArchiveTune-16.1-Merge, Wiedergabe unter Android 18, KI-Mixe,
Release v1.0.18): `docs/progress-runde13.md` im Android-Repo. Das iPad selbst ist von diesem
PC aus nicht erreichbar; alles hier ist im Simulator-CI geprüft (Build, Unit- und UI-Tests),
nicht auf dem Gerät.

| Punkt | Inhalt | Stand |
|---|---|---|
| KI-Mixe | wie Android, gleicher Parser, gleiche 8 Testfälle | erledigt |
| 1 | Cover-Morph Mini-Player → Player; Player → Lyrics | erledigt (Player → Lyrics gab es schon) |
| 2 | Lyrics: Sänger-Spuren und Namensblase, LRC.red, synchronisierte YouTube-Music-Lyrics, Versatz global und pro Song | erledigt |
| 3 | Crossfade im Stil eines Mixes | erledigt |
| 4 | Tempo/Tonhöhe mit Voreinstellungen, Sleep-Timer als Drehregler | erledigt |
| 5 | EQ mit Frequenzkurve, neue Speicher- und Download-Übersicht | erledigt |
| 6 | Sperrbildschirm-Tasten einstellbar (so weit iOS es zulässt) | erledigt |
| – | ONNX Runtime nicht mehr auf GitHub (Build kaputt) | ersetzt durch Microsofts NuGet-Paket |
| – | 61 deutsche Texte wären im Build englisch gewesen | behoben |

Nicht übernommen (wie vereinbart): USB-DAC/libusb, Android Auto, Android-Widgets,
Erkennungs-Blase.

## KI-Mixe

- Karte „KI-Mixe“ in der Bibliothek (Filter „Alle“ und „Playlists“). Kandidaten sind die
  zuletzt gehörten Songs, nummeriert wie auf Android; Anfrage an OpenRouter mit dem Schlüssel
  aus Einstellungen → Songtext → KI-Übersetzung, `response_format: json_object` mit zweitem
  Versuch ohne bei HTTP 400, Zeitlimit 180 s (ein Denk-Modell brauchte auf dem Pixel 65–80 s).
- `AIMixResponseParser.swift` ist eine Übertragung von Androids `AiMixResponseParser`:
  `<think>` und Codeblöcke weg, balancierte JSON-Stücke, abgeschnittenes JSON bis zum letzten
  vollständigen Mix reparieren, andere Schlüssel (`playlists`, `songIds`, `tracks`,
  `suggestions` …), als letzte Möglichkeit eine Textliste.
- Jeder Song wird über Kandidatennummer, ID, Titel-Abgleich oder die YouTube-Music-Suche
  aufgelöst. Die Mixe werden als lokale Playlists gespeichert; ein neuer Lauf ersetzt die Mixe
  des vorigen.
- Fehlermeldungen nur als eigene Kurztexte (kein Schlüssel, nichts gehört, Antwort nicht
  lesbar, kein Song gefunden, keine Verbindung), nie die Rohantwort.
- `AIMixResponseParserTests`: die 8 Fälle von Android mit erfundenen Namen.

## 1. Cover-Morph

`CoverMorph.swift`: Beim Öffnen und Schließen des Players (Tippen oder Ziehen) fliegt eine
Kopie des Covers von der Position im Mini-Player zur Position im Player und zurück; Größe und
Eckenradius werden mit dem Fortschritt interpoliert. Das echte Player-Cover ist währenddessen
ausgeblendet. Player → Lyrics hatte das iPad schon (`matchedGeometryEffect` „player-cover“).
Tests: `CoverMorphTests` (Interpolation, Endpunkte).

## 2. Lyrics

- **Sänger-Spuren:** Bei TTML mit mindestens zwei Stimmen (`ttm:agent`) stehen die Zeilen
  der ersten Stimme auf der eingestellten Seite, die der anderen auf der Gegenseite (bei
  zentrierten Lyrics bleibt alles mittig); dazu eine Namensblase mit dem Sänger.
  `LyricsLanesTests`.
- **LRC.red** als weitere Quelle nach Unison (Titel bereinigt, Hauptkünstler, Bewertung der
  Treffer).
- **YouTube Music synchronisiert:** Zeitstempel über den ANDROID_MUSIC-Client, wie in
  ArchiveTune.
- **Versatz:** pro Song wie bisher oder „Gleicher Versatz für alle Songs“ (global).
- Tests (`LyricsRound13Tests`) nur mit erfundenen Platzhalterzeilen.

## 3. Crossfade-Stil

Einstellungen → Wiedergabe → „Übergangsstil“: Weich, Anstieg (Tiefpass auf dem alten Song),
Filter (Bässe beider dünner), Band (alter Song wird langsamer wie ein stoppendes Tonband).
Kurven aus ArchiveTunes Smart Mix (`CrossfadeStyles.swift`), umgesetzt mit mpv-Filtern auf
den zwei mpv-Instanzen; Band berücksichtigt ein eingestelltes Tempo. `CrossfadeStylesTests`.

## 4. Tempo/Tonhöhe, Sleep-Timer

- Sheet „Tempo und Tonhöhe“ im Player-Menü: Regler plus Voreinstellungen (Original, Slowed,
  Daycore, Üben, Sped up, Nightcore, Chipmunk, Tief). Tempo über mpvs `speed`, Tonhöhe über
  einen lavfi-Filter (`asetrate` + `atempo`), damit sich beides getrennt einstellen lässt.
  `TempoPitchTests`.
- Sleep-Timer als Drehregler (`SleepTimerDial`), `SleepTimerDialTests`.

## 5. EQ, Speicher, Downloads

- **EQ:** glatte Kurve (Catmull-Rom) durch die Bandpunkte statt gerader Stücke, ohne
  Überschwingen. `EqualizerCurveTests`.
- **Speicher-Übersicht** (Einstellungen → Downloads): Gesamtbelegung, gestapelter Balken nach
  Downloads/Bildern/Lyrics, Anteil je Kategorie, freier Platz auf dem Gerät.
  `StorageOverviewTests`.
- **Download-Übersicht** (Bibliothek → Downloads): Anzahl und Gesamtgröße, Sortierung nach
  Hinzugefügt, Name oder Größe (auf- oder absteigend, wird gemerkt), Tabs „Geladen“/„Läuft“
  solange etwas in der Warteschlange ist, Karte mit Gesamtfortschritt („12,3 MB von 58,0 MB“),
  laufenden, wartenden und fehlgeschlagenen Songs und „Alle abbrechen“.
  `DownloadOverviewTests`.

## 6. Sperrbildschirm

Android kann die Tasten der Medien-Benachrichtigung frei belegen; iOS bietet auf dem
Sperrbildschirm und im Kontrollzentrum nur feste Plätze. Einstellbar sind daher:
Vor/Zurück oder 15 s zurück/vor, dazu eine Like-Taste an/aus.

## ONNX Runtime (KI-Sync)

`microsoft/onnxruntime-swift-package-manager` und sogar `microsoft/onnxruntime` liefern auf
GitHub 404, `download.onnxruntime.ai` hat ein ungültiges Zertifikat. Die Paketauflösung schlug
fehl, die App baute nicht mehr. Forks, die die Binärdateien woanders hosten, habe ich wegen des
Lieferketten-Risikos nicht genommen.

Ersatz: Microsofts NuGet-Paket `Microsoft.ML.OnnxRuntime` (von Microsoft Corporation signiert,
Präfix auf nuget.org verifiziert), Version 1.31.1 wie auf Android. Es enthält ein
iOS-xcframework (Gerät, Simulator, Mac Catalyst).
- `scripts/fetch_onnxruntime.sh` lädt das Paket in CI, prüft den SHA-512 gegen den Wert aus
  dem nuget.org-Katalog und entpackt nur das xcframework nach `Vendor/OnnxRuntime/` (nicht im
  Repo). `build_ipa.sh` ruft es als Erstes auf.
- `Vendor/OnnxRuntime` ist ein lokales Swift-Paket: `COrtShim` (C) kapselt die C-API (eine
  CPU-Sitzung, ein Float-Eingang, ein Float-Ausgang), `OrtCtcSession` ist die Swift-Schicht,
  die `CtcEmissions` nutzt.
- Den Shim habe ich unter Linux gegen die linux-x64-Bibliothek desselben Pakets geprüft:
  kleines Testmodell, drei Läufe hintereinander, Fehlerpfad bei fehlendem Modell,
  AddressSanitizer ohne Befund.

## Deutsche Texte

`build_ipa.sh` erzeugt `Localizable.strings` bei jedem Build neu aus `languages/*.json`.
61 deutsche Texte aus Runde 12 und 13 (EQ pro Gerät, PS5-Stick, KI-Mixe, Versatz,
Crossfade-Stile, Tempo/Tonhöhe, Speicher, Sperrbildschirm) standen nur in der erzeugten Datei
und wären im Build englisch gewesen. Sie stehen jetzt in `languages/de.json`; ein Vergleich
vorher/nachher zeigt keinen verlorenen Text.

## Stand am Ende der Runde

**Erledigt:** alle Punkte oben. Simulator-CI (Lauf 47674265545, wip ed404f0): Build grün,
alle 227 Unit-Tests grün, darunter die neuen (`AIMixResponseParserTests`, `CoverMorphTests`,
`LyricsRound13Tests`, `LyricsLanesTests`, `CrossfadeStylesTests`, `TempoPitchTests`,
`SleepTimerDialTests`, `EqualizerCurveTests`, `StorageOverviewTests`,
`DownloadOverviewTests`). Crossfade-Messung im Simulator: 3 s und 10 s Überlappung ohne
Lücken und ohne Pegelsprung, Überspringen und Pause sauber. Release iPad v0.8.26.

Die zwei UI-Rundgänge scheiterten wie schon in Runde 12 an Dingen, die vom Runner und von
YouTube abhängen (UI-Tests blockieren kein Release):
- Für den Testsong gab es keine „Am häufigsten wiederholt“-Daten, also keinen Drop-Knopf.
- Hochformat: Der Tipp auf die Songtext-Pille kam nicht an (offen seit Runde 12). Der Player
  war normal sichtbar, das Cover nach dem Morph wieder eingeblendet.
- Querformat: Lyrics öffneten („Keine Songtexte gefunden“ für diesen Song), später lief eine
  UI-Abfrage in einen Timeout.

**Offen:**
- Auf einem echten iPad ist nichts davon getestet (nur Simulator). Besonders zu prüfen:
  Crossfade-Stile und Tempo/Tonhöhe hörbar, KI-Sync mit der neuen ONNX-Runtime, Sperrbildschirm.
- Auf Android hat ArchiveTune ein neues Onboarding und eine neue Über-Seite; das iPad behält
  seine eigenen.
