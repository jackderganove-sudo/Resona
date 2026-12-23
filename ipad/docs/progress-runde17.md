# Runde 17 – Mixcloud und SoundCloud als weitere Quellen (iPad + Android)

Gleiche Datei in beiden Repos (`Resona/docs/progress-runde17.md`,
`Resona-Android/docs/progress-runde17.md`). Recherche und Entscheidungen:
Projektdatei `runde17/mixcloud-recherche.md`. Arbeitsstand auf dem Branch
`claude/project-thread-go5hd0` (beide Repos), noch nicht auf wip/main.

| Punkt | Inhalt | Stand |
|---|---|---|
| 1 | Gemeinsame Quellen-Abstraktion + Mixcloud-API/Extraktion | Android-Modul `:sources` (reines Kotlin, später Desktop), iPad `Resona/Sources`; Unit-Tests grün |
| 2 | Mixcloud-Wiedergabe über die eigenen Player | Android ExoPlayer (5-MB-Bereiche, kein Disk-Cache), iPad mpv; Fehlermeldung + offizielles Widget als Ausweg |
| 3 | Mixcloud in der App | Such-Tab, DJ-/Tag-Seiten, Badge überall, Tracklist im Player, Sperrbildschirm, Radio, Home-Regal „DJ-Mixe“, keine Download-Knöpfe |
| 4 | SoundCloud | Kern wie yt-dlp, Such-Tab, Künstler/Playlists/Alben, HLS-Wiedergabe, Cloudmark-Badge, Go+-Vorschau, Downloads aus dem Stream |
| 5 | Such-Tab „Alle“, tägliche Prüfung, Doku | „Alle“ mischt YouTube Music + SoundCloud + Mixcloud, Duplikate zusammengefasst; tägliche CI-Prüfung schlägt bei kaputter Extraktion fehl |

## Gemeinsame Quellen-Abstraktion

`MusicSource` (Suche, Details, Stream, Related) mit `SourceCapabilities`
(„darf herunterladen“, „hat Lyrics“, „ist Mix“, „nur Vorschau“). YouTube Music bleibt
wie es ist; andere Quellen haben Media-IDs `<quelle>:<schlüssel>`
(`mixcloud:/dj/mix/`, `soundcloud:123`), Künstler-IDs `mixcloud:<dj>` /
`soundcloud:<user-id>`. Diese IDs erreichen nie YouTube-Endpunkte (Player, Lyrics per ID,
SponsorBlock, Most Replayed, Module-Audio, Vorladen).

## Mixcloud

- Metadaten über die offizielle API (api.mixcloud.com): Suche Mixe/DJs/Tags, Tag-Seiten
  (beliebt/neu), DJ-Profile und -Mixe. `/popular/` und `/new/` gibt es nicht mehr
  (12/2026), Listen kommen über Tags. Rate-Limit: 403/429 mit Retry-After → Pause für
  alle Anfragen; Antworten 10 min (Listen) / 24 h (Details) im Speicher.
- Tracklist und Streams über die GraphQL-API der Website; Stream-URLs Base64 + XOR wie
  yt-dlp (Unlicense, CREDITS). Reines HTTP reicht (keine Browser-TLS-Imitation).
- Nur Streaming, eine Abfrage pro Wiedergabe, nichts vorgeladen, kein Disk-Cache.
- Fehler (Land, Wiedergabelimit, exklusiv, nicht gefunden, Limit, Netz) mit eigener
  Meldung; bei Extraktions-/Netzfehlern „Im Mixcloud-Player abspielen“ (offizielles
  Widget, sichtbar).
- Logo: Mixcloud erlaubt Drittanbietern kein Logo → neutrales Wolken-Symbol + „Mixcloud“.

## SoundCloud

- Wie yt-dlp über die API der Web-App (api-v2) mit deren öffentlicher client_id
  (Emils Entscheidung 13.12., Verstoß gegen API-Regel 19 bekannt). Die client_id steht
  2026 als `"clientId"` im HTML von soundcloud.com (die alte Suche in den JS-Bundles
  bleibt als Ausweg), wird gespeichert und bei 401/403 einmal neu gelesen.
- Suche Tracks/Künstler/Playlists/Alben, Künstlerprofile (Tracks, Playlists),
  Playlists/Alben (Stub-Tracks in 50er-Paketen nachgeladen), Related als Radio.
- Streams: HLS AAC 160k zuerst; `abr_*` und verschlüsselte (DRM) Varianten übersprungen.
  Android: Items vorab als HLS typisiert, Segmente direkt vom CDN ohne Disk-Cache.
- Go+-Tracks: nur 30-s-Vorschau → „Vorschau“-Pille, Hinweis im Player mit
  „Auf YouTube Music suchen“, im Radio/Autoplay übersprungen.
- Lyrics wie bei YouTube über Titel/Künstler (YouTube-Anbieter ausgelassen), aus bei
  Sets über 20 min.
- Badge: offizielle Cloudmark (orange, unverändert, verlinkt auf soundcloud.com).
- Downloads (4c): alle vollständigen Tracks (Emil 13.12., nicht nur „downloadable“),
  Go+-Vorschauen nie. Der Download-Endpunkt `tracks/<id>/download` antwortet ohne
  Login mit 403, deshalb wird der AAC-Stream (HLS, 160 kbit/s) als m4a gespeichert.
  Ein vorhandener Download behält seinen Menüeintrag auch nach einem Neustart.
- Pixel-Test 1.0.24 (13.12.): Mixcloud-Mix 1 h 56 min, Spulen, Pause, Bildschirm aus,
  Benachrichtigung „via Mixcloud“, SoundCloud-Wiedergabe, „Alle“, Download + offline
  ok. Nachgebessert: Badge im Mini-Player, Offline-Menü nach Neustart.

## Such-Tab „Alle“

Reihenfolge der Tabs: Alle · YouTube Music · SoundCloud · Mixcloud. „Alle“ zeigt die
YouTube-Music-Ergebnisse wie bisher und darunter „Weitere Quellen“ (SoundCloud-Tracks
und Mixcloud-Mixe abwechselnd, mit Badge). Gleicher Song (Titel ohne Zusätze wie
„(Official Video)“, überlappender Künstler, Dauer ±3 s; auch „Künstler - Titel“) wird
nur einmal gezeigt, YouTube Music bevorzugt. Gleiche Regeln und Tests in Kotlin und
Swift (`SourceMerge`).

## Tests

- Unit-Tests mit gekürzten echten Antworten aus CI (keine Audiodaten, Stream-URLs und
  client_id ersetzt): Android `:sources:test` (Mixcloud, SoundCloud, SourceMerge),
  iPad `MixcloudSourceTests`, `SoundCloudSourceTests`, `SourceMergeTests`.
- Tägliche Prüfung: Workflow „Sources check“ (Resona-Android, 05:17 UTC) mit
  `scripts/sources/probe.py`: Mixcloud-Stream (GraphQL + Entschlüsselung + HEAD) und
  SoundCloud (client_id, Test-Track, Stream-URL); schlägt bei Fehlern fehl.
- Offen: Pixel-Gerätetest (Mix 60+ min, Spulen, Pause, Bildschirm aus), iPad-Simulator
  mit echter Wiedergabe.
