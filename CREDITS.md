# Credits

Resona builds on the work of others. Code-level licences are listed in the app
(About → licences) and in the source headers; this file lists data sources
whose licence matters for how Resona uses them.

## Lyrics data

| Source | What Resona uses | Licence | Notes |
|---|---|---|---|
| [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) | Index `metadata/raw-lyrics-index.jsonl` and single TTML files from `raw-lyrics/`, fetched on demand (raw.githubusercontent.com, jsDelivr as fallback); index cached on the device and revalidated at most once a day | [CC0-1.0](https://github.com/amll-dev/amll-ttml-db/blob/main/LICENSE) (public domain dedication, checked 2026-12-08) | No attribution required; Resona still shows "AMLL TTML DB" and the TTML author's GitHub name as the lyrics source. Nothing from the database is bundled with the app. |

## Vendored code

| Project | Where | Licence | Notes |
|---|---|---|---|
| [Accompanist Lyrics UI](https://github.com/6xingyv/accompanist-lyrics-ui) v2.0.0-rc.4 | Android: `third_party/accompanist-lyrics-ui/` (karaoke renderer of the Enhanced lyrics mode) | Apache-2.0 (`LICENSE` in that folder) | Copied instead of the Maven artifact so Resona's word styles (Fill/Glow/Bounce/Wave/Off) can hook into the draw phase; every change is listed in `RESONA_CHANGES.md` there. The iPad has its own renderer. |

Same file in both repos (`Resona/CREDITS.md`, `Resona-Android/CREDITS.md`).
