# Runde 15 – Lyrics-Ausbau + Alltagsverbesserungen (iPad + Android)

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde15.md`,
`Resona-Android/docs/progress-runde15.md`). Grundlage: `docs/recherche-runde14.md`.
Jeder Punkt ist ein eigenes Release (Android v1.0.x, iPad v0.8.x).

| Punkt | Inhalt | Stand |
|---|---|---|
| 1 | AMLL-TTML-DB als Lyrics-Quelle | Release Android v1.0.19, iPad v0.8.27; Pixel-Test offen |
| 2 | Wort-Animationen für alle synchronisierten Songs | Release Android v1.0.20, iPad v0.8.28 |
| 3 | Lyrics-Editor | Release Android v1.0.20, iPad v0.8.29 |
| 4 | Radio ohne Wiederholungen | Release Android v1.0.20, iPad v0.8.30 |
| 5 | Animierter Cover-Hintergrund + Bass-Puls | Release Android v1.0.20, iPad v0.8.31 |
| 6 | Warteschlangen-Extras | Release Android v1.0.20, iPad v0.8.32 |

## 1. AMLL-TTML-DB

**Better Lyrics deckt AMLL nicht ab.** Stichprobe am 08.12. mit 12 Songs, die in der
AMLL-DB stehen: `lyrics-api.boidu.dev` lieferte bei 11 nichts, bei einem andere
Zeitstempel als die AMLL-Datei. Darum ein eigener Anbieter.

- **Lizenz:** Datenbank CC0-1.0 (geprüft 08.12.), Eintrag in `CREDITS.md`. Nichts aus
  der DB liegt in der App; Quelle und GitHub-Name des TTML-Autors werden angezeigt.
- **Abruf:** Index `metadata/raw-lyrics-index.jsonl` (~1,7 MB, ~3500 Einträge) von
  raw.githubusercontent.com, jsDelivr als Ersatz; auf dem Gerät gespeichert, höchstens
  einmal am Tag mit ETag neu geprüft, offline wird der gespeicherte genutzt. Einzelne
  TTML-Dateien nur bei einem Treffer, danach im normalen Lyrics-Cache wie bei den
  anderen Anbietern. Beim App-Start wird der Index im Hintergrund vorgewärmt.
- **Zuordnung:** Titel (alle Titelvarianten der DB: Original, Umschrift, Übersetzung),
  Künstler (jeder Künstler einzeln), ISRC/Spotify/Apple-Music-ID wenn vorhanden.
  Klammern, „feat.“ und „ - Zusatz“ zählen nicht, Versionswörter (Live, Remix,
  Acoustic, Sped up …) müssen auf beiden Seiten gleich sein. Bei mehreren Dateien
  gewinnt die neueste. Dauer: `<body dur>` ist das Ende der letzten Zeile, nicht die
  Songlänge – geprüft wird nur, dass keine Zeile nach dem Songende (+3 s) liegt.
- **Rangfolge:** silbengenau (3) > Wort-Sync (2) > Zeilen-Sync (1) > Text (0).
  Silbengenau = mindestens drei Stellen, an denen getimte Teile ohne Leerzeichen
  aneinanderstoßen (TTML-Spans, erweitertes LRC). AMLL steht in der Anbieterliste
  vorn (auch bei gespeicherter eigener Reihenfolge wird es vorne eingefügt) und kann
  in den Lyrics-Einstellungen ausgeschaltet werden.
- **Tests:** je 10 (Android) bzw. 11 (iPad) Unit-Tests mit erfundenen Titeln und
  Platzhaltertexten (Index lesen, neueste Datei, Titelvarianten/feat., Versionswörter,
  Künstler/IDs, Zeitformat, Dauer-Prüfung, Silben-Erkennung, Reihenfolge). Live-Probe
  gegen die echte DB: 3 Songs gefunden (silbengenau erkannt), Live-Version und
  erfundener Titel richtig nicht zugeordnet; erster Abruf 1,8 s inkl. Index, danach
  ~0,1 s. Ins Log nur Anzahl, Dateiname, Dauer.
- **CI:** Android Build + Unit-Tests grün; iPad 236 Unit-Tests grün, nur die drei
  bekannten datenabhängigen UI-Tests rot.
- **Offen:** Test auf dem Pixel (war beim Release nicht im WLAN erreichbar).

## 2. Wort-Animationen mit geschätztem Timing

- **Schätzung** (`WordTimingEstimator`, gleiche Regeln, Konstanten und Testfälle auf
  beiden): nur für Zeilen mit Start (und evtl. Ende), aber ohne Wörter; echte
  Wort-Zeiten gewinnen immer. Gewicht pro Wort = Silben (Vokalgruppen, ein Zeichen
  CJK/Kana/Hangul = eine Silbe, Ziffern halb), mindestens 1. Pausen nach `, ; :` 0,5
  und nach `. ! ? …` 0,8 Silben. Natürliches Tempo 0,28 s pro Silbe mit 25 % Luft,
  höchstens 92 % der Lücke bis zur nächsten Zeile; ein bekanntes Zeilenende wird genau
  ausgefüllt.
- **Kennzeichnung:** Im Lyrics-Menü steht „Wortzeiten geschätzt“, wenn die Wörter
  geschätzt sind.
- **Stile:** Füllen (Standard) / Glow / Bounce / Wave / Aus, in den Lyrics-Einstellungen.
  Android: der Karaoke-Renderer von Accompanist Lyrics UI (Apache-2.0) liegt jetzt als
  Quellcode unter `third_party/` (Änderungen in `RESONA_CHANGES.md`), damit die Stile in
  der Draw-Phase laufen – keine Recomposition pro Frame. iPad: eigener `KaraokeRenderer`.
- **Tests:** iPad 13, Android 8 Unit-Tests mit erfundenen Platzhalterzeilen (Silben,
  CJK, Pausen, Lücke/Zeilenende, echte Zeiten bleiben).
- **Messung iPad (Simulator-CI, Render-Benchmark pro Stil, Mittel pro Frame):**
  Füllen 2,29 ms, Glow 3,24 ms, Bounce 0,96 ms, Wave 2,11 ms, Aus 4,03 ms – alle weit
  unter 16,7 ms (60 Hz).
- **CI:** iPad 275 Unit-Tests grün (Ende der Runde 285), nur die bekannten UI-Tests rot
  (Sprung zur Drop-Stelle, Landscape-Start-Timeout). Android Build + Unit-Tests grün.
- **Pixel-Messung (Android):** siehe unten; Ziel ≤ 0,5 % janky Frames.

<!-- device-tests-r15:start -->
### Pixel-Messung Wort-Animationen (12.12.2026, `scripts/device-tests-runde15.sh`)

Build: wip de8086d35 (app-gms-mobile-arm64-release.apk), Pixel 11 Pro, Android 17, Lautstärke 2
CPU fest auf 60 % (policy0 1536 MHz, policy2 1920 MHz, policy6 2323 MHz), 20 s pro Variante

| Lage | Hintergrund | Wortzeiten | Stil | Janky | Frames | 90./99. Perzentil |
|---|---|---|---|---|---|---|
| hoch | Canvas | echt | fill | 0.00 % | 0/1723 | 13/17 ms |
| hoch | Canvas | echt | glow | 0.06 % | 1/1705 | 12/15 ms |
| hoch | Canvas | echt | bounce | 0.00 % | 0/1716 | 11/14 ms |
| hoch | Canvas | echt | wave | 0.12 % | 2/1717 | 11/15 ms |
| hoch | Canvas | – | off | 0.09 % | 2/2133 | 10/14 ms |
| hoch | Canvas | geschätzt | fill | 0.06 % | 1/1721 | 11/15 ms |
| hoch | Canvas | geschätzt | glow | 0.00 % | 0/1715 | 11/15 ms |
| hoch | Canvas | geschätzt | bounce | 0.12 % | 2/1711 | 11/15 ms |
| hoch | Canvas | geschätzt | wave | 0.00 % | 0/1714 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | echt | fill | 0.12 % | 2/1702 | 12/16 ms |
| hoch | Cover animiert + Bass-Puls | echt | glow | 0.06 % | 1/1707 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | echt | bounce | 0.00 % | 0/1708 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | echt | wave | 0.00 % | 0/1703 | 12/16 ms |
| hoch | Cover animiert + Bass-Puls | – | off | 0.18 % | 3/1689 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | geschätzt | fill | 0.00 % | 0/1707 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | geschätzt | glow | 0.06 % | 1/1720 | 12/16 ms |
| hoch | Cover animiert + Bass-Puls | geschätzt | bounce | 0.06 % | 1/1704 | 11/15 ms |
| hoch | Cover animiert + Bass-Puls | geschätzt | wave | 0.00 % | 0/1723 | 11/15 ms |
| quer | Canvas | echt | fill | 0.00 % | 0/1705 | 9/11 ms |
| quer | Canvas | echt | glow | 0.00 % | 0/1694 | 8/11 ms |
| quer | Canvas | echt | bounce | 0.00 % | 0/1706 | 8/10 ms |
| quer | Canvas | echt | wave | 0.06 % | 1/1701 | 9/11 ms |
| quer | Canvas | – | off | 0.00 % | 0/2111 | 8/11 ms |
| quer | Canvas | geschätzt | fill | 0.06 % | 1/1708 | 8/10 ms |
| quer | Canvas | geschätzt | glow | 0.00 % | 0/1709 | 8/11 ms |
| quer | Canvas | geschätzt | bounce | 0.00 % | 0/1704 | 8/11 ms |
| quer | Canvas | geschätzt | wave | 0.00 % | 0/1704 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | echt | fill | 0.00 % | 0/1718 | 9/11 ms |
| quer | Cover animiert + Bass-Puls | echt | glow | 0.00 % | 0/1701 | 9/11 ms |
| quer | Cover animiert + Bass-Puls | echt | bounce | 0.00 % | 0/1689 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | echt | wave | 0.00 % | 0/1691 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | – | off | 0.12 % | 2/1684 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | geschätzt | fill | 0.00 % | 0/1696 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | geschätzt | glow | 0.06 % | 1/1694 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | geschätzt | bounce | 0.00 % | 0/1713 | 8/11 ms |
| quer | Cover animiert + Bass-Puls | geschätzt | wave | 0.00 % | 0/1696 | 8/11 ms |

**Ergebnis:** alle 36 Varianten ≤ 0,18 % janky (Ziel ≤ 0,5 %), 99. Perzentil höchstens
17 ms hochkant, 12 ms quer – keine Optimierung nötig. Die 7 Varianten „quer + Cover
animiert“ (bounce/wave/aus echt, alle vier geschätzt) wurden am selben Abend nachgemessen,
nachdem das Pixel kurz aus dem WLAN gefallen war.

Songtext-Screenshots nur lokal (`build/device-tests-r15/private/`), nicht in docs/.
<!-- device-tests-r15:end -->

## 3. Lyrics-Editor

- „Bearbeiten“ im Lyrics-Menü öffnet den Editor: Text und Zeilen ändern, Zeilen- und
  Wortzeiten per Tippen setzen, ±10 ms, Rückgängig, LRC/TTML importieren und exportieren.
- Speichern legt die **eigene Version** des Songs an (rangiert über allen Anbietern);
  „Original wiederherstellen“ im Editor holt den Anbieter zurück. Selbst-Sync und KI-Sync
  aktualisieren die eigene Version, wenn es eine gibt.
- Gleiches Modell und gleiche Testfälle auf beiden Plattformen (erfundene Platzhalterzeilen).
- **Pixel (Android 17):** Zeile gestempelt (03.60 → 50.72), +10 ms (→ 50.73), Rückgängig,
  Platzhalterzeile als „Eigene Version“ gespeichert, Zurücksetzen holt YouLyPlus zurück.
  Dabei gefunden und behoben: der Text-Button „Rückgängig“ drückte den Titel auf zwei
  Zeilen („bearbeite/n“) – jetzt ein Icon, Titel einzeilig.

## 4. Radio ohne Wiederholungen

- Radio überspringt Songs aus den letzten 3 Stunden bzw. den letzten 50 gehörten Songs;
  mehrere Startsongs wechseln sich ab; statt zu wiederholen wird nachgeladen.
- **Pixel:** Radio aus dem laufenden Song gestartet – 0 von 50 Songs der neuen
  Warteschlange standen in den 30 zuletzt gehörten (letzte 3 h / letzte 50 Plays laut
  `event`-Tabelle), keine Dopplungen in der Warteschlange.

## 5. Animierter Cover-Hintergrund + Bass-Puls

- Neuer Hintergrund „Cover animiert“: das Cover, einmal unscharf gerechnet (96 px), dreht
  sich langsam in drei großen Ebenen; im Canvas-Modus bekommen Songs ohne Canvas das auch.
- Optionaler **Bass-Puls**: Android tiefpassfiltert den eigenen Mono-Mix bei 150 Hz im
  Audio-Prozessor der App (nur solange ein pulsierender Hintergrund sichtbar ist), um
  ~250 ms versetzt passend zum AudioTrack-Puffer. iPad: MPVKit hat keine passenden
  FFmpeg-Filter, daher dekodiert eine zweite, stumme mpv-Instanz den Song (mono 11 kHz)
  zu Kicks über die Medienzeit. Nie über das Mikrofon.
- Steht still bei Pause, im Hintergrund, im Energiesparmodus (iPad zusätzlich bei
  „Bewegung reduzieren“).
- Hinweis: der Hintergrund gilt für den Songtext-Bildschirm (Hintergrund „Standard“) und
  den Player, wenn dessen Hintergrundstil „Verlauf“ ist.

## 6. Warteschlangen-Extras

- **Nach diesem Song stoppen** (Player-Menü und Sleep-Timer).
- Kopf der Warteschlange zeigt die **Restzeit** (Rest des Songs + alle danach,
  tempoabhängig), z. B. „51 Songs · 2h 51m 15s · noch 2h 47m 37s“.
- **An Position einfügen…** im Song-Menü (1 … Größe+1; gezählt wird die ganze
  Warteschlange inklusive bereits gespielter Songs davor).
- **Wischen** links/rechts irgendwo im Player = nächster/vorheriger Song (abschaltbar).
- **Weiter gedrückt halten** = 2× Tempo solange gehalten, kurzes Tippen springt weiter
  (abschaltbar).
- **Sanftes Pausieren/Fortsetzen**, Standard 200 ms (0–1000 ms, 0 = aus).
- **Pixel:** Restzeit stimmt; „Nach diesem Song stoppen“ lädt den nächsten Song nach 27 ms
  und bleibt pausiert; Halten → Tempo 2,0, Loslassen → 1,0, kein Sprung; Wischen links/rechts
  wechselt den Song; Fade −14 dB nach 123 ms beim Pausieren, Fortsetzen von −∞ auf 0 dB in
  ~230 ms; Einfügen an Position 3 landete direkt hinter dem laufenden Song (davor stand
  ein gespielter Song).

## Pixel 11 Pro (Android 17, gerootet) – Einrichtung und Grundchecks

- Neu gekoppelt, fester adb-Port 5555 im Heim-WLAN über ein Magisk-Modul (Details,
  FRITZ!Box-Reservierung und Root-Werkzeuge in `docs/pixel-root.md`). Die Apps setzen
  nie Root voraus; Root dient nur zum Messen (CPU-Takt fest), für Backups vor riskanten
  Tests und für Netz-Tests.
- Resona (neuester grüner Build) und ShizuBox neu installiert, mit dem bestehenden
  Schlüssel signiert; ShizuBox läuft mit Shizuku über Root.
- **Android-17-Checks:** Abspielen, Pause/Fortsetzen, Songwechsel, Bildschirm aus (40 s
  liefen weiter), Audiofokus mit Wecker (pausiert, setzt ~3 s nach „Stopp“ fort). Der
  Android-18-Fix aus Runde 13 bleibt drin.
- **Stream-Fix (Android):** eingeloggt endete ein Fehler der BotGuard-Token-Engine
  (Weiterleitungsschleife, HTTP 500, kaputte WebView, Token-Timeout) bei nicht
  heruntergeladenen Songs gelegentlich in „Kein Stream verfügbar“. Jetzt greift auch dann
  der app-eigene Multi-Client-Resolver (iOS zuerst, braucht kein Token); 4 Unit-Tests.

## Offen nach Runde 15

- Pixel: Bass-Puls sichtbar prüfen (Einstellung „Cover animiert“ + „Bass-Puls“ ließ sich
  setzen, die Performance ist gemessen; der Blick auf das Pulsieren selbst fehlt noch).
- Pixel: Stream-Fallback eingeloggt mit gesperrtem BotGuard-Host (`root.sh net-block`)
  gegenprüfen.
- iPad-UI-Tests, schon vor dieser Runde rot: „Zum Drop springen“ landet beim zweiten Sprung
  an anderer Stelle (75 s / 213 s), und im Hochformat erscheint der ✕-Knopf der Lyrics
  nach dem Tipp auf den Kopf nicht. Unit-Tests sind grün; die Ursache ist noch offen.
- iPad: die Tiefpass/Hochpass-Varianten des Crossfades wirken nicht (MPVKits FFmpeg hat
  die Filter nicht) – dort nur Lautstärke-Kurven.

## Nicht in dieser Runde (nächste Schritte)

Nummern = Top 10 in `docs/recherche-runde14.md`.

- 3: AutoEq-Profile für den EQ pro Gerät
- 4: Lyrics auf dem Sperrbildschirm und schwebende Lyrics
- 6: Offline-Mixe aus dem Verlauf plus Verlauf-Import
- 7: Linux-Desktop (Compose Desktop + libmpv)
- 8: Library-Sync zwischen den eigenen Geräten im Heimnetz
