# Runde 18 – Mixe aus dem Verlauf und Verlauf-Import (iPad + Android)

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde18.md`,
`Resona-Android/docs/progress-runde18.md`). Grundlage: Recherche Runde 14, Top 10 Nr. 6
(Namida: Offline-Generatoren aus dem Verlauf, Verlauf-Import).

| Punkt | Inhalt | Stand |
|---|---|---|
| 0 | Vice-Theme/-Icon geprüft | eigenes Design (Sonnenuntergang, Palmen, Resona-Logo, eigene Farben); kein Logo, Schriftzug oder Motiv eines Spiels, nichts mit „GTA“ im Namen. Nur ein Code-Kommentar im Icon-Generator nannte das Spiel, umformuliert. Kein eigenes Release (keine App-Änderung) |
| 1 | Verlauf vollständig und quellenübergreifend | Android DB 41→42, iPad Migration v9 (nur Ergänzungen, keine Daten weg) |
| 2 | Offline-Mixe „Für dich aus deinem Verlauf“ | Startseite nach dem ersten Regal, sechs Mixe, als Playlist speicherbar |
| 3 | Verlauf-Import (Einstellungen) | Last.fm (Name oder Export), Spotify, Google Takeout; Vorschau, Duplikate, Rückgängig |
| 4 | Nächster Schritt | Runde 19, siehe unten |

## Gemeinsame Regeln

Reine Logik ohne Plattform-Abhängigkeiten, gleiche Konstanten und gleiche Testfälle:

- Android: Modul `:history` (reines Kotlin/JVM, später auch für den Desktop),
  `ListenRules`, `HistoryMixes`, `HistoryImport`, `ImportMatching`; Tests `:history:test`
  (laufen im Release-Workflow mit).
- iPad: `Trop/Resona/History/` mit denselben Namen, Tests `ListenRulesTests`,
  `HistoryMixesTests`, `HistoryImportTests`, `ImportMatchingTests`.
- Testdateien (`lastfm-*.csv/json`, `spotify-extended.json`, `takeout-watch-history.*`)
  sind erfunden (ausgedachte Künstler und Titel), keine echten Exporte, keine Songtexte.

## Punkt 1: Verlauf

Jede Wiedergabe wird mit Zeitpunkt, Hördauer, Quelle und „übersprungen“ gespeichert:

- `event` bekommt `source` (youtube, soundcloud, mixcloud, local), `durationMs` /
  `duration_ms` (Songlänge beim Hören), `skipped` und `importId` / `import_id`.
  Alte Zeilen: Quelle aus der Song-ID (SoundCloud/Mixcloud/lokal), nicht übersprungen;
  iPad ergänzt die Länge aus der Songtabelle.
- Übersprungen: Wiedergabe über der Verlaufsschwelle, aber vor der Hälfte des Songs beendet
  (bei langen Mixen reichen 10 Minuten). Unbekannte Länge zählt nie als übersprungen.
- Neue Tabelle `listen_skip`: Wiedergaben unter der Schwelle (ab 1 s). Bewusst getrennt von
  `event`, damit Statistik, „Meistgehört“ und Rückblick unverändert bleiben.
- Testmodus (Android) und „Verlauf aus“ schreiben weder Events noch Skips.
- iPad: Hördauer wird auf die Songlänge begrenzt (die Uhr läuft auch in Pausen weiter).
- Neue Tabellen für Punkt 3: `history_import` (ein Import, rückgängig machbar) und
  `import_match` (gemerkte Zuordnungen Titel/Künstler → Song).
- Android-Migration über die vorhandene Schema-Abgleich-Migration (fügt Spalten mit
  Standardwerten hinzu, kopiert alle Zeilen), iPad über `ALTER TABLE ADD COLUMN`.

## Punkt 2: Mixe aus dem Verlauf

Komplett lokal, ohne Netz und ohne API-Schlüssel. Signal je Song: nicht übersprungene
Wiedergabe +1, übersprungene (Event „übersprungen“ oder Skip unter der Schwelle) −1. Songs
mit Wert ≤ 0 im jeweiligen Zeitraum erscheinen nie. Reihenfolge bei Gleichstand: Wert,
dann zuletzt gehört, dann Song-ID. Höchstens 30 Songs je Mix.

| Mix (Reihenfolge) | Regel | Untertitel |
|---|---|---|
| Vor einem Jahr | gleiches Datum vor einem Jahr ±3 Tage | „Rund um den 13. Dezember 2025“ |
| Um diese Uhrzeit | letzte 90 Tage, gleiche Tageszeit (Morgen 5–10, Mittag 11–13, Nachmittag 14–17, Abend 18–21, Nacht 22–4), gleicher Wochentag zählt doppelt | „Typisch für Sonntagabend“ |
| Unterschätzt | 1–3 Wiedergaben, nie übersprungen, im Schnitt ≥ 90 % gehört, Länge bekannt; neueste zuerst | „Komplett gehört, selten gespielt“ |
| Lange nicht gehört | Wert ≥ 5 insgesamt, seit über 60 Tagen nicht gelaufen | „Frühere Favoriten, seit über 2 Monaten nicht gelaufen“ |
| Deine Dauerbrenner | Wert ≥ 2 in den letzten 30 Tagen | „Deine Top-Songs der letzten 30 Tage“ |
| Entdeckt im <Monat> | zum ersten Mal (nicht übersprungen) im letzten vollen Monat gehört, Wert > 0; zu wenige → bis zu zwei Monate weiter zurück | „In diesem Monat zum ersten Mal gehört“ |

- Mindestmenge: Bereich erst ab 50 gezählten Wiedergaben über mindestens 7 Tage; jeder
  Mix braucht 8 Songs, sonst ist er ausgeblendet.
- Startseite: nach dem ersten Regal (Quick Picks), vor „DJ-Mixe“. Karte mit 2×2-Cover,
  Titel, Untertitel. Tippen öffnet den Mix (Android eigener Bildschirm, iPad Sheet):
  Abspielen, Zufällig, „Als Playlist speichern“ („<Titel> · <Datum>“), Songliste.
- Importierte Einträge fließen ein (Emil, 13.12.).

## Punkt 3: Verlauf-Import

Einstellungen › (Android: Verhalten › Hörverlauf, iPad: Inhalt › Datenschutz) ›
„Verlauf importieren“.

- Quellen: Last.fm per Benutzername (`user.getRecentTracks`, 200 je Seite, Schlüssel der
  App) oder Export-Datei (CSV von lastfm.ghan.nl / lastfm-to-csv, JSON-Seiten);
  Spotify „Erweiterter Streaming-Verlauf“ (`Streaming_History_Audio_*.json`, mehrere
  Dateien auf einmal, Podcasts ausgelassen, `ts` ist das Ende → Start = `ts − ms_played`,
  unter 30 s = Skip); Google Takeout `watch-history.json` / `.html` (nur Einträge mit
  Kopf „YouTube Music“ bzw. music.youtube.com, Werbung und gelöschte Videos ausgelassen,
  englische und deutsche Datumsangaben). ZIP-Dateien vorher entpacken.
- Zuordnung ohne Raten: YouTube-Einträge direkt über die Video-ID; sonst erst die eigene
  Bibliothek, dann die YouTube-Music-Songsuche. Angenommen nur bei gleichem bereinigtem
  Titel (ohne Klammern, „feat.“, „- Remastered 2011“), überlappendem Künstler und, wenn
  bekannt, Länge ±3 s. Alles andere steht in der Liste „Nicht zugeordnet“. Treffer und
  Nicht-Treffer werden gemerkt (Nicht-Treffer 7 Tage), ein zweiter Import sucht nicht neu.
- Vorschau vor dem Schreiben: Einträge, Zeitraum, Trefferquote, „Schon im Verlauf“,
  „Werden importiert“. Duplikat = gleicher Song innerhalb von 150 s zu einem vorhandenen
  Eintrag (eigene Wiedergaben, frühere Importe) oder innerhalb von 30 s in derselben Datei.
- Importierte Einträge tragen die Import-ID, jeder Import steht unter „Importe“ und lässt
  sich als Ganzes rückgängig machen.
- Android: Vordergrunddienst (dataSync) mit Fortschritt in der Benachrichtigung und
  „Abbrechen“; Hinweis, wenn die Vorschau fertig ist. iPad: läuft, solange die App offen
  ist (iPadOS kennt keinen Vordergrunddienst), plus die kurze Hintergrundzeit.
- Ins Log nur Anzahlen, keine Titel.

## Punkt 4: Nächster Schritt – Runde 19

**Runde 19 = Desktop-App für Linux** (Recherche Runde 14, Nr. 7 und 8):

- Compose Multiplatform im Android-Repo (Resona-Android), gemeinsame Module wie `:sources`
  und `:history` direkt weiterverwenden.
- Wiedergabe über libmpv (wie auf dem iPad: Crossfade-Filter, Tempo/Tonhöhe übertragbar).
- MPRIS (Medientasten, Desktop-Mediensteuerung), Tray, Mini-Player-Fenster.
- Heimnetz-Sync zwischen Android, iPad und Desktop: serverlos, Kopplung per QR-Code,
  gleicht Likes, Playlists und Verlauf ab (der Verlauf aus Runde 18 mit Quelle, Skips und
  Import-IDs ist dafür die Grundlage).
