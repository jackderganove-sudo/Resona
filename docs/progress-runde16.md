# Runde 16 – Reste, iPad-Bugs, AutoEq, Lyrics außerhalb der App (iPad + Android)

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde16.md`,
`Resona-Android/docs/progress-runde16.md`). Grundlage: „Offen nach Runde 15“ in
`docs/progress-runde15.md` und die Top 10 in `docs/recherche-runde14.md` (Nr. 3 und 4).
Jeder Punkt ist ein eigenes Release (Android v1.0.x, iPad v0.8.x).

| Punkt | Inhalt | Stand |
|---|---|---|
| 0 | Reste aus Runde 15 (v1.0.20, Stream-Ausweichweg, Bass-Puls auf Video) | Release Android v1.0.21; iPad (Bass-Puls-Fix) v0.8.34 |
| 1 | iPad: Drop-Sprung, Lyrics-✕, rote UI-Tests, Crossfade-Filter | Release iPad v0.8.33 (alle UI-Tests grün) |
| 2 | AutoEq-Profile im EQ pro Gerät | Release Android v1.0.22; iPad v0.8.34 |
| 3 | Lyrics außerhalb der App | Release Android v1.0.23; iPad (Bild-in-Bild) v0.8.34 |

## 0. Reste aus Runde 15

### Android v1.0.20
Veröffentlicht (Release auf GitHub, ntfy).

### Stream-Ausweichweg mit gesperrtem BotGuard-Host (Pixel, eingeloggt)
`root.sh net-block` für `www.google.com` und `www.gstatic.com`, danach `net-reset`
(Regeln geprüft leer).

- Der Fix aus Runde 15 greift: `BotGuardTokenGenerator` meldet den Netzfehler jetzt als
  `PoTokenException`; im Log steht „Token engine network error (SocketException)
  (login true) … trying the app's own clients (iOS first)“. Vorher brach die Wiedergabe
  mit einer rohen IOException ab.
- Die Ausweich-Clients selbst bekamen in diesem künstlichen Fall trotzdem nichts:
  IOS/ANDROID_VR/WEB_REMIX/MWEB/WEB_CREATOR „Temporarily blocked“ (YouTube sperrt den
  Song nach den vorherigen Fehlversuchen für einige Minuten), VISIONOS „UNPLAYABLE“
  (Bot-Prüfung), WEB ohne passendes Format. Ergebnis: Der Ausweichweg wird erreicht,
  aber ohne BotGuard verweigert YouTube die Alternativen – das ist keine App-Sache.
- Nach dem Freigeben kam für einige Minuten bei allen gestreamten Songs „BotGuard request
  was redirected more than 5 times“ (das Bild vom 08.12.); vom PC lieferte die
  Challenge-Seite dabei 200. Danach spielte alles wieder – vorübergehend, auf YouTubes
  Seite.

### Bass-Puls: sichtbar und im Takt (Pixel, Bildschirmaufnahme)
Aufnahmen mit `screenrecord` im Player (Hintergrund „Cover animiert“, Bass-Puls an bzw.
aus), Auswertung der Randstreifen-Helligkeit gegen die Bass-Hüllkurve (150 Hz) der
App-eigenen, gecachten Audiodatei. Videos und Einzelbilder blieben lokal und sind
gelöscht.

- **Sichtbar:** mit Puls schwankt der Rand um 2,0 Graustufen (Standardabweichung), ohne
  Puls um 0,02; Korrelation mit der Bass-Hüllkurve 0,42 bzw. 0,14 (z = 6,0 gegen 2,8).
  Die Videodatei mit Puls ist bei gleicher Länge doppelt so groß (mehr Bewegung).
- **Warum es in Runde 15 „nicht zu sehen“ war:** dort lief die Messung im Lyrics-Bildschirm,
  dessen Hintergrund bei Emil „Theme folgen“ ist (einfarbig). Der Player-Verlauf dahinter
  lief und pulsierte unsichtbar weiter → behoben: verdeckt der Lyrics-Bildschirm den Player
  ganz, steht der Verlauf still (Akku).
- **Takt:** Die Korrelation hat genau eine scharfe Spitze (0,44), der Puls folgt also den
  Bässen – aber zu früh. Mit gemessenem Aufnahmestart (Startverzögerung von
  `screenrecord` per Benachrichtigungsleiste bestimmt: ~0,3 s) lag der Puls ~0,6 s vor dem
  Schlag. Ursache: Der Bass-Prozessor läuft dem Lautsprecher um mehr als die
  angenommenen 250 ms voraus (größerer AudioTrack-Puffer).
- **Fix:** Jeder Bass-Wert trägt jetzt zusätzlich seine Songposition (Media3 übergibt sie
  beim Flush der Audio-Prozessoren als `StreamMetadata.positionOffsetUs`). Alle 0,5 s
  vergleicht der Meter sie mit `player.currentPosition` (das ExoPlayer aus den
  AudioTrack-Zeitstempeln rechnet, inkl. Ausgabeweg) und nutzt die gemessene
  Verzögerung, geglättet. Gilt auch für Bluetooth. Unit-Tests für die Zuordnung
  Position → Verarbeitungszeit und die Glättung.
- **Nachmessung mit dem Fix (Pixel, Lautsprecher):** gemessene Verzögerung 640–683 ms
  (statt angenommener 250 ms). Neue Aufnahme: die beste Übereinstimmung mit der
  Bass-Hüllkurve liegt 10 ms neben dem erwarteten Start (Korrelation 0,50, eine scharfe
  Spitze) – der Puls sitzt auf dem Schlag. Rest-Unsicherheit ±0,1 s durch die
  Startverzögerung von `screenrecord`.
- **iPad:** liest den Bass-Wert schon seit Runde 15 an der Mediaposition (PlaybackClock),
  ohne Latenzannahme. Neuer Simulator-Fall `-ResonaCrossfadeTest pulse`: Testsong mit
  erfundenen, unregelmäßigen 60-Hz-Kicks, Puls an, Player offen; das CI-Skript nimmt den
  Simulator auf. Eine DEBUG-Markierung oben links wechselt alle 0,25 s Medienzeit die
  Farbe, so lässt sich jedes Videobild einer Songposition zuordnen.
- **iPad-Befund: Der Puls lief im Simulator nie.** Die stille Dekodierung brach sofort ab
  (0 Bytes, nur `MPV_EVENT_SHUTDOWN`). Ursache: mpv mit `idle=no` beendet sich über
  libmpv, wenn die Playlist beim ersten Blick noch leer ist – ein Wettlauf mit dem
  folgenden `loadfile`. Unter Linux mit libmpv nachgestellt: 50 ms zwischen Start und
  `loadfile` → 0 Bytes; mit `idle=once` (auf die erste Datei warten, danach beenden)
  jedes Mal vollständig. Betrifft auch echte iPads, sobald das Gerät dort kurz
  ausgelastet ist (z. B. beim Songwechsel). Fix: `idle=once`, ebenso für die
  Filter-Probe, deren zufällige „keine Audiodaten“-Zeile (Punkt 1) dieselbe Ursache hatte.
- **iPad-Messung danach:** Zeitleiste fertig 0,5 s nach Songstart (4009 Schritte für
  40 s). Der Testlauf liest alle 20–30 ms den Pegel, den der Hintergrund bekommt: auf
  allen 41 Kicks im Messfenster steigt er innerhalb von 150 ms auf ≥ 0,96 (Mittel 0,98),
  davor 0,09; keine Spitze ohne Kick. Spitze im Median 69 ms nach dem Kick (Abtastung
  ~30 ms plus Anstieg der Hüllkurve). Aus dem Video allein ließ sich das nicht messen:
  die 5-%-Vergrößerung eines weichen Verlaufs ist nach der Kompression nicht von der
  normalen Bewegung des Verlaufs zu trennen, und die Simulator-Aufnahme hat ungleichmäßige
  Bildzeiten (Markierungswechsel 0,06–0,4 s statt 0,25 s).

## 1. iPad-Bugs

### Rote UI-Tests: Drop-Sprung und Lyrics-✕ – gemeinsame Ursache
Der Drop-Knopf im Player hatte dasselbe Accessibility-Label wie sein Menüeintrag („Zum
Drop springen“).

- Der Test tippte deshalb den Knopf *hinter* dem Menü statt den Eintrag: Der erste Sprung
  tat nichts, der zweite sprang von woanders aus – daher „landet an anderer Stelle“.
- `dismissLeftoverMenu()` fand immer diesen Knopf, hielt ihn für ein offenes Menü und
  tippte zum Schließen an den oberen Rand – das klappte den Player zu. Der folgende Tipp
  auf den Kopf traf die Lyrics nicht mehr, darum „erscheint das ✕ nicht“.
- Fix in der App: eigenes Label „Drop“ mit Hinweis „Tippen springt zum Drop, Halten zeigt
  mehr“ (auch für VoiceOver eindeutiger). Fix im Test: Menü-Suche schließt den Knopf aus.

### Danach noch rot – und warum
- **Zeitanzeige lesen:** `elapsedSeconds()` las die Labels Element für Element; wurde ein
  Zeit-Label dazwischen neu gezeichnet, brach XCTest den ganzen Test ab („No matches found
  for Element at index …“). Jetzt aus *einem* Snapshot des Baums.
- **✕ erscheint nach Tipp:** Der Tipp auf 7,5 % Höhe landet inzwischen unter dem Kopf
  (Quellenzeile / erste Lyrics-Zeile) und spulte dorthin, statt ✕/⋯ zu zeigen. Tipp und
  Wisch-zum-Schließen setzen jetzt auf der Kopfleiste an (Hochformat Songleiste,
  Querformat die Zeile der versteckten Knöpfe).
- **✕ versteckt:** `isHittable` auf dem unsichtbaren ✕ (Deckkraft 0) liefert nicht `false`,
  sondern bricht den Test ab („Activation point invalid“). Unsichtbare ✕/⋯ sind jetzt
  `disabled` und für VoiceOver ausgeblendet; der Test zählt nur aktivierte Knöpfe mit
  Rahmen auf dem Bildschirm. `accessibilityHidden` allein nahm sie nicht aus dem
  XCUITest-Baum.
- **Drop-Sprung 53 / 50 s:** Die erste Messung kam nach einem Screenshot, die zweite
  sofort – beide jetzt direkt nach dem Sprung.
- **Fenster:** Tests nehmen das größte Fenster statt `windows.firstMatch` (mit vorbereitetem
  Bild-in-Bild kam ein 0×0-Fenster zuerst, Koordinaten landeten bei 0,0).
- **Crossfade-Prüfung „pause“** war immer rot: Die Lücken-Prüfung zählte die Pause selbst.
  Lücken zwischen Pause und Fortsetzen (+0,3 s) zählen nicht mehr; mit den Rohdaten des
  vorigen Laufs geprüft: alle fünf Fälle grün.

### Crossfade Tiefpass/Hochpass
MPVKit baut FFmpeg mit `--disable-filters` und einer kurzen Liste; `lowpass`, `highpass`
und die Shelf-Filter fehlen, `firequalizer` ist dabei. Die Varianten laufen jetzt über
`firequalizer` mit einer Verstärkungs-Formel (Butterworth 2. Ordnung als
`gain`-Ausdruck), die während des Fades per `af-command` nachgeführt wird. Der
Simulator-Lauf misst das mit einer stummen mpv-Instanz (ao=pcm, Sinustöne) gegen die
berechnete Kurve (±3 dB).

- **`af-command` braucht ein Ziel:** Ohne viertes Argument antwortet mpv „error running
  command“ (unter Linux mit mpv 0.42 nachgestellt); mit Ziel `firequalizer` klappt es.
- **Messung:** Der Befehl wird nach `playback-restart` geschickt; der 4-s-Ton war vorher
  schon komplett dekodiert und gefiltert (−9 dB = unverändert). Jetzt 12-s-Ton, gemessen
  ab Sekunde 6. Ergebnis im Simulator: Tiefpass 650 Hz bei 3 kHz −26,6 dB (soll −26,6),
  per `af-command` −26,6 dB, Hochpass 1,2 kHz bei 100 Hz −42,1 dB (soll −43,2).
- **Zufällige Zeile „keine Audiodaten“:** gleiche Ursache wie beim iPad-Bass-Puls
  (`idle=no`, siehe Punkt 0); seit `idle=once` in zwei Läufen alle Zeilen grün.

## 2. AutoEq-Profile

- **Lizenz:** AutoEq (Jaakko Pasanen) steht komplett unter MIT, auch `results/` mit den
  Messungen von oratory1990, crinacle, Innerfidelity, Rtings u. a. (geprüft 12.12.). Eintrag
  in `CREDITS.md`; der Lizenztext liegt neben dem Bundle (`LICENSE-AutoEq.txt`). Kein
  AutoEq-Code, nur die veröffentlichten Parameter.
- **Bundle:** nur parametrisch, ein Profil pro Modell (die Quelle, die AutoEq in
  `results/README.md` empfiehlt), eine Zeile je Modell: `Name|Quelle|Preamp|T fc gain q,…`.
  6033 Modelle, 1,1 MB (375 KB gepackt), erzeugt mit `scripts/autoeq_bundle.py`
  (Resona-Android). **Online:** optionale Suche im vollständigen `results/INDEX.md`
  (~850 KB, einmal pro Sitzung) und Laden einzelner `ParametricEQ.txt`.
- **Erkennung:** Beim Wechsel auf ein externes Ausgabegerät (Bluetooth/USB) ohne eigenes
  AutoEq-Profil sucht ein unscharfer Namensvergleich das Modell (Füllwörter wie „LE_“,
  „Wireless“, „(1A2B)“ fallen weg; Abkürzungen QC/MTW; Ziffern müssen gleich sein, sonst
  wäre XM3 = XM4; Tippfehler kosten Punkte; Kopfhörer ≠ Earbuds). Treffer ab 0,7 →
  Frage „AutoEq-Profil für <Modell> verwenden?“ mit „Verwenden“, „Nie für dieses Gerät“,
  „Nicht jetzt“. Soundcore Space One → „Anker Soundcore Space One“ (oratory1990).
- **Teil des EQ pro Gerät (Runde 12):** Profil und Stärke gehören zum EQ-Stand des
  Ausgabegeräts und wechseln mit ihm. Im EQ-Bildschirm: aktuelles Profil mit Kurve,
  Stärke 0–100 %, Preamp-Anzeige, Entfernen, Suche lokal und online.
- **Preamp:** −(höchster Punkt der Gesamtkurve bei der gewählten Stärke), damit nichts
  übersteuert; bei 100 % weicht er bei ≤ 5 % der Profile um mehr als 1 dB von AutoEqs
  eigenem Wert ab (Test über jedes 25. Profil).
- **Android:** eigener Media3-Audio-Prozessor (Biquad-Kaskade nach RBJ pro Kanal plus
  Preamp-Verstärkung, ohne Profil durchgereicht) – unabhängig vom System-Equalizer und
  von DynamicsProcessing, also auch mit Bit-genauer Ausgabe aus.
- **iPad:** mpv-Filterkette `volume=<Preamp>dB,firequalizer=…gain_entry=…` – MPVKit hat
  keine Biquad-Filter. Die Kurve wird auf einem 1/5-Oktav-Raster plus Mitten- und
  −3-dB-Punkten jedes Filters abgetastet (Abweichung zur exakten Biquad-Kurve ≤ 0,12 dB,
  mit FFmpeg auf dem PC gegengeprüft); firequalizer nimmt höchstens ~100 Einträge, das
  größte Profil braucht weniger als 95 (Test).
- **Tests:** Android 12, iPad 8 Unit-Tests mit gleichen Fällen: Bundle, Space One, gängige
  BT-Namen (WH-1000XM5, LE_WH-1000XM4, Galaxy Buds2 Pro, MOMENTUM 4, AirPods Pro, Bose QC
  Ultra), kein Treffer für Lautsprecher/Auto, XM3 ≠ XM4, Textformat, Filterformen,
  Stärke, Preamp; Android zusätzlich die Verarbeitung im Prozessor gegen die Kurve.
- **Pixel (13.12.):** EQ-Dialog → Karte „AutoEq-Kopfhörerprofil“; Suche „Space One“ findet
  „Anker Soundcore Space One“ (oratory1990), Kurve wird gezeichnet, Stärke 100 % →
  Preamp −4,7 dB, 50 % → −2,4 dB; „Profil entfernen“ und „Standard-EQ verwenden“ stellen
  den vorherigen Zustand wieder her. **Offen:** die Frage beim Verbinden mit echten
  Bluetooth-Kopfhörern – beim Test war kein Kopfhörer verbunden (Erkennung des Namens
  ist per Unit-Test abgedeckt).

### Nebenbei gefunden: Einstellungen gingen bei jedem App-Start verloren (Android)
Die Schema-Migration aus ArchiveTune (seit dem Merge in Runde 13) löschte beim Öffnen des
DataStore jeden Schlüssel, der nicht in `PreferenceKeys.kt` deklariert ist. Betroffen
waren alle Resona-Einstellungen, die woanders definiert sind: **EQ pro Ausgabegerät**
(`resonaOutputEq` – nach jedem Start aus dem globalen EQ neu angelegt, eigene Kurven je
Gerät also weg), Play/Pause-Überblendung, Smart Downloads und die neuen
Live-Lyrics-Schalter. Aufgefallen auf dem Pixel: „Schwebende Lyrics“ war nach einem
Neustart wieder aus. Jetzt werden nur deklarierte Schlüssel mit falschem Typ umgewandelt,
unbekannte bleiben. Zwei Unit-Tests; auf dem Pixel geprüft (Schalter übersteht Update und
zwei Neustarts). Schon verlorene Werte lassen sich nicht zurückholen – die Sicherungen
vom 13.12. haben denselben Stand.

## 3. Lyrics außerhalb der App

### Android
- **Gemeinsamer Takt:** `ResonaLiveLyrics` (im MusicService) rechnet aktuelle Zeile,
  Wort und nächste Zeile nur, solange eine Ansicht sie anfordert, und schläft bis zum
  nächsten Zeilen-/Wortwechsel (Player-Ereignisse wecken sofort). Liest dieselben Formate
  wie der Lyrics-Bildschirm: TTML (BetterLyrics/AMLL, mit Wortzeiten) und LRC; ohne
  Wortzeiten schätzt es wie in Runde 15. Ist eine der beiden Ansichten an, lädt die App
  die Lyrics beim Songwechsel, auch ohne geöffneten Lyrics-Bildschirm.
- **Sperrbildschirm** (Einstellungen → Songtext → „Lyrics außerhalb der App“, aus als
  Standard): beim Ausschalten des Bildschirms, nur während Musik läuft und es synchrone
  Lyrics gibt, eine Ansicht über der Sperre (`showWhenLocked`): aktuelle Zeile mit
  Wort-Hervorhebung, nächste Zeile, Zurück/Pause/Weiter, nach oben wischen schließt.
  Schließt sich beim Entsperren, nach 60 s Pause und wenn der Song keine Lyrics hat.
  Start über eine Vollbild-Benachrichtigung (lautloser Kanal). **Bitte nicht stören**
  unterdrückt solche Benachrichtigungen bei ausgeschaltetem Bildschirm – dann versucht
  die App zusätzlich einen direkten Start; Android erlaubt den nur, wenn „Über anderen
  Apps einblenden“ erlaubt ist (sonst bleibt bei Bitte nicht stören die normale Sperre).
  Zuerst kam die Ansicht gar nicht: `setSilent()` packt die Benachrichtigung in eine
  Gruppe „nur Zusammenfassung meldet sich“, SystemUI verwirft dann die Vollbild-Absicht.
- **Zeile in der Medien-Benachrichtigung: nicht umgesetzt.** Ab Android 13 zeigt die
  Medien-Benachrichtigung nur die Metadaten der MediaSession; eine Zeile dort hieße, den
  Titel pro Zeile zu ändern – das sähen auch Auto, Bluetooth-Anzeige und Uhr.
- **Schwebende Lyrics:** kleine Leiste über anderen Apps mit aktueller und nächster Zeile;
  ziehen verschiebt (Position bleibt), Tippen öffnet Resona, seitlich wischen blendet sie
  bis zum nächsten Song aus, Größe 80–160 % und Deckkraft 30–100 % einstellbar. Nur
  während Musik läuft, Resona nicht im Vordergrund ist und der Bildschirm entsperrt ist.
  Braucht „Über anderen Apps einblenden“ (Schalter führt in die Systemeinstellung).
  Hinweis zum Testen: Die System-Einstellungen blenden fremde Overlays absichtlich aus.
- **Akku (Pixel, Musik läuft, je 30 s):**

  | Ansicht | Bilder | App-CPU |
  |---|---|---|
  | schwebende Leiste, zuerst (200-ms-Farbübergang je Wort) | 1294 | – |
  | schwebende Leiste, jetzt (ein Bild pro Wort-/Zeilenwechsel) | 55 | 6,8 s |
  | ohne Leiste | 0 | 5,9–7,6 s |
  | Sperrbildschirm, zuerst (320-ms-Übergang je Zeile, 120 Hz) | 462 | – |
  | Sperrbildschirm, jetzt | 33–37 | 6,9 s |
  | normale Sperre, Bildschirm an | – | 7,6 s |

  Der Unterschied liegt in der Streuung der Wiedergabe (Streamen/Dekodieren); messbar ist
  nur die Zahl der Bilder. Die schwebende Leiste ruht bei gesperrtem oder ausgeschaltetem
  Bildschirm ganz. Der Sperrbildschirm ist schwarz (auf OLED sparsamer als ein
  Hintergrundbild).
- **Tests:** 5 Unit-Tests (Zeilen/Wörter, Instrumental-Lücken, Schlafzeit, TTML aus dem
  Cache, LRC). Pixel: Leiste erscheint über dem Taschenrechner, Ziehen, Wegwischen,
  kommt beim nächsten Song wieder, Tippen öffnet den Player; Sperrbildschirm bei Bitte
  nicht stören, Pause/Weiter/Zurück, Wischen schließt. Alle Test-Einstellungen danach
  zurückgesetzt (Schalter aus, Overlay-Erlaubnis wieder Standard).


### iPad (Bild-in-Bild)
- **Technik:** `LyricsPiP` gibt einer `AVSampleBufferDisplayLayer` ein gerendertes Bild
  pro Zeilen- oder Wortwechsel (aktuelle Zeile mit Wort-Hervorhebung, nächste Zeile,
  Titel/Interpret); kein Video und keine Bildschleife. Dazwischen schläft der Takt
  (`LiveLyricsTimeline`, gleiche Logik wie Android `ResonaLiveLyrics`, ohne Wortzeiten
  geschätzt wie in Runde 15). Läuft nur, solange das Bild-in-Bild-Fenster offen ist.
  Play/Pause im Fenster steuert die Musik.
- **Start:** Lyrics-Menü → „Lyrics im Bild-in-Bild“, oder automatisch beim Verlassen der
  App, während Musik läuft (Einstellungen → Songtext → „Lyrics im Bild-in-Bild beim
  Verlassen der App“, Standard aus). Sperrbildschirm-Ansicht und schwebende Leiste gibt es
  auf dem iPad nicht; Bild-in-Bild ist der iOS-Weg für Inhalte über anderen Apps.
- **Live Activity: nicht umgesetzt.** Bräuchte eine eigene Widget-Erweiterung im IPA, und
  ActivityKit ist für seltene Statuswechsel gedacht, nicht für eine neue Zeile alle paar
  Sekunden (Apple drosselt häufige Aktualisierungen). Live Activities sind außerdem vor
  allem fürs iPhone gedacht. Bild-in-Bild deckt den Zweck ab.
- **Akku (Simulator-CI, Platzhalter-Song, App-CPU inkl. mpv je 20 s):**

  | Lauf | mit PiP | ohne PiP | Bilder mit PiP |
  |---|---|---|---|
  | ohne PiP direkt nach Songstart, dann mit PiP | 2,38 s | 5,52 s | 20 |
  | mit PiP direkt nach Songstart, dann ohne | 5,18 s | 2,54 s | 20 |
  | beide warm (25 s Vorlauf), r16-ipad-check | 3,45 s | 3,04 s | 20 |
  | beide warm (25 s Vorlauf), Release-Lauf wip `2be8a5e` | 1,74 s | 1,88 s | 20 |

  Teuer sind die ersten 20 s nach Songstart (Puffern, Dekodieren, Bass-Zeitleiste), egal
  ob mit oder ohne PiP. Warm gemessen liegt PiP in der Streuung der Wiedergabe (−0,14 bis
  +0,41 s); messbar ist wie auf Android nur die Zahl der Bilder: 1 pro Sekunde statt 60
  bei einer Bildschleife.
- **Tests:** 4 Unit-Tests für `LiveLyricsTimeline`; Simulator-Fall `pip` (startet, aktiv,
  Bilder, CPU mit und ohne PiP, Beispielbild nur als CI-Artefakt, nie in docs/).

## iPad-Release v0.8.34 (Punkt 0 Bass-Puls idle=once + Punkt 2 AutoEq + Punkt 3)

### Simulator-Lauf 13.12., Suche „numb linkin park“ (wip `c15acef`)
- Build grün, 296 Unit-Tests grün, Crossfade alle fünf Fälle grün, Filter-Probe diesmal
  ohne „keine Audiodaten“-Zeile (alle sechs Zeilen ✓).
- test2Landscape grün (Drop-Knopf da, Sprung korrekt), test3–6 grün.
- **Rot: test1Portrait** „no drop button (no most-replayed data for this song)“.
- **Ursache laut Screenshots:** Hochformat spielte nicht das Original, sondern einen
  Fan-Upload „Linkin Park - Numb (Live …)“ eines anderen Kanals – die Auswahl „Zeile
  enthält Linkin Park“ traf auch diesen. Querformat spielte das Original. Der Test wählt
  jetzt nach genauem Titel „Numb“ und Interpret „Linkin Park“.
- **Zusätzlich gefunden (App-Fehler, nicht sicher die Ursache dieses Laufs):** `MostReplayedService` speicherte *jedes* Ergebnis im Cache,
  auch `nil` nach Netzfehler, Zeitüberschreitung oder Nicht-200-Antwort. Ein einziger
  schlechter Moment (auf dem CI-Runner häufiger) versteckte Kurve und Drop-Knopf für diesen
  Song bis zum Neustart der App.
- **Fix:** Nur echte `next`-Antworten (200, JSON mit `contents`/`frameworkUpdates`) werden
  gespeichert, auch „hat keine Kurve“. Fehlschläge werden bis zu dreimal versucht
  (1 s / 3 s Abstand) und nie gespeichert – beim nächsten Öffnen kommt ein neuer Versuch.
  3 neue Unit-Tests (Wiederholung bis Antwort, Antwort ohne Kurve nicht wiederholt,
  Aufgeben nach drei Fehlschlägen). UI-Test wartet bis 25 s auf den Drop-Knopf (statt 8 s).

### Nachlauf r16-ipad-check `9485229` (mit Fix + Punkt 3): Drop-Knopf in beiden Lagen weg
- Der Wiederholungs-Fix allein half nicht: diesmal fehlten die Daten im Hoch- *und*
  Querformat (302 Unit-Tests, Crossfade, Filter-Probe, PiP grün). Die App protokollierte die
  Abfrage gar nicht, die Ursache war aus dem Job-Log nicht zu sehen.
- Die UI-Tests spielen schon einen lokalen Testton statt des YouTube-Streams, weil CI-IPs
  die Bot-Prüfung bekommen; die Meistgehört-Abfrage ging aber weiter live an YouTube.
- **Jetzt:** Jede Abfrage wird protokolliert (`Most replayed <id>: heatmap (n segments)` /
  `answer without heatmap` / `failed: HTTP 429 …`, `network: …`, `JSON without contents …`).
  Im UI-Test (nur DEBUG) bekommt ein Song ohne echte Daten eine erfundene Kurve (Spitze bei
  60 % von 3 min, Drop bei ~105 s), höchstens zwei Versuche (≤ 21 s). Der Test gibt im
  Job-Log `[portrait] most replayed: …` aus – echte Daten oder „fixture after …“ mit Grund.

## Nächste Schritte
- **Nr. 6: Verlaufs-Mixe + Verlauf-Import** (beide Plattformen): Mixe aus dem eigenen
  Hörverlauf; Import eines bestehenden Verlaufs.
- **Danach Nr. 7/8: Desktop-App mit Heimnetz-Sync.**
- Offen aus Runde 16: Die AutoEq-Frage beim Verbinden echter Bluetooth-Kopfhörer ist auf
  dem Pixel noch nicht mit Gerät getestet (keine Kopfhörer verbunden). Auf dem iPad ist der
  Drop-Test im CI von live abgefragten YouTube-Daten abhängig; ohne Daten nimmt er eine
  erfundene Kurve, der Grund steht im Job-Log.

