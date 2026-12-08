# Runde 15 – Lyrics-Ausbau + Alltagsverbesserungen (iPad + Android)

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde15.md`,
`Resona-Android/docs/progress-runde15.md`). Grundlage: `docs/recherche-runde14.md`.
Jeder Punkt ist ein eigenes Release (Android v1.0.x, iPad v0.8.x).

| Punkt | Inhalt | Stand |
|---|---|---|
| 1 | AMLL-TTML-DB als Lyrics-Quelle | Release Android v1.0.19, iPad v0.8.27; Pixel-Test offen |
| 2 | Wort-Animationen für alle synchronisierten Songs | iPad v0.8.28; Android fertig auf `wip`, Release wartet auf die gfxinfo-Messung am Pixel |
| 3 | Lyrics-Editor | offen |
| 4 | Radio ohne Wiederholungen | offen |
| 5 | Animierter Cover-Hintergrund | offen |
| 6 | Warteschlangen-Extras | offen |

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
- **CI:** iPad 275 Unit-Tests grün, nur die bekannten UI-Tests rot (Portrait-Sprung zur
  Drop-Stelle, Landscape-Start-Timeout). Android Build + Unit-Tests grün.
- **Offen:** Android-Release erst nach der gfxinfo-Messung am Pixel (Ziel ≤ 0,5 %
  janky Frames mit Blur und Canvas) – das Pixel war im WLAN nicht erreichbar.

## Nicht in dieser Runde (nächste Schritte)

Nummern = Top 10 in `docs/recherche-runde14.md`.

- 3: AutoEq-Profile für den EQ pro Gerät
- 4: Lyrics auf dem Sperrbildschirm und schwebende Lyrics
- 6: Offline-Mixe aus dem Verlauf plus Verlauf-Import
- 7: Linux-Desktop (Compose Desktop + libmpv)
- 8: Library-Sync zwischen den eigenen Geräten im Heimnetz
