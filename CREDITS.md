# Credits

Resona builds on the work of others. Code-level licences are listed in the app
(About → licences) and in the source headers; this file lists data sources
whose licence matters for how Resona uses them.

## Lyrics data

| Source | What Resona uses | Licence | Notes |
|---|---|---|---|
| [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) | Index `metadata/raw-lyrics-index.jsonl` and single TTML files from `raw-lyrics/`, fetched on demand (raw.githubusercontent.com, jsDelivr as fallback); index cached on the device and revalidated at most once a day | [CC0-1.0](https://github.com/amll-dev/amll-ttml-db/blob/main/LICENSE) (public domain dedication, checked 2026-12-08) | No attribution required; Resona still shows "AMLL TTML DB" and the TTML author's GitHub name as the lyrics source. Nothing from the database is bundled with the app. |

## Headphone measurements

| Source | What Resona uses | Licence | Notes |
|---|---|---|---|
| [AutoEq](https://github.com/jaakkopasanen/AutoEq) by Jaakko Pasanen (commit 7ae0f56d5307) | Parametric EQ results (`results/**/<model> ParametricEQ.txt`): one profile per model (the source AutoEq recommends in `results/README.md`), 6033 models compacted to one line each (~1.1 MB, `scripts/autoeq_bundle.py` in Resona-Android). Optional online search in AutoEq's `results/INDEX.md` and download of single profiles from raw.githubusercontent.com | [MIT](https://github.com/jaakkopasanen/AutoEq/blob/master/LICENSE) (whole repository incl. `results/`, checked 2026-12-12) | The licence text ships next to the bundle (`LICENSE-AutoEq.txt`). Measurements in the results come from oratory1990, crinacle, Innerfidelity, Rtings, Headphone.com and other reviewers credited by AutoEq; the app shows "measured by <source>" for every profile. Only the published EQ parameters are used, no AutoEq code. |

## Music sources

| Source | What Resona uses | Licence / terms | Notes |
|---|---|---|---|
| [yt-dlp](https://github.com/yt-dlp/yt-dlp) Mixcloud extractor (`yt_dlp/extractor/mixcloud.py`) | Logic re-implemented natively (Kotlin `sources/…/mixcloud/`, Swift `Trop/Resona/Sources/Mixcloud/`): GraphQL `cloudcastLookup`, stream URL decoding (Base64 + XOR), `restrictedReason` handling, 5 MB chunks | [The Unlicense](https://github.com/yt-dlp/yt-dlp/blob/master/LICENSE) (checked 2026-12-13) | No yt-dlp code is bundled. Resona adds the mix sections (tracklist) to the query. |
| [yt-dlp](https://github.com/yt-dlp/yt-dlp) SoundCloud extractor (`yt_dlp/extractor/soundcloud.py`) | Logic re-implemented natively: client_id from the web app (cached, renewed on 401/403), api-v2 search/resolve/related, transcoding → stream URL, preview detection | The Unlicense | Since 12/2026 the web page carries `"clientId"` in its page data; Resona reads that first, then the JS bundles like yt-dlp. |
| [Mixcloud API](https://www.mixcloud.com/developers/) | Search, tag lists, DJ profiles, mix details (`api.mixcloud.com`) | Mixcloud terms | Mixcloud is named in text and with a neutral symbol ("via Mixcloud"): Mixcloud grants no logo licence to third-party apps. Tapping the badge opens the mix on mixcloud.com. |
| SoundCloud | Search, profiles, playlists, streams (`api-v2.soundcloud.com`) | SoundCloud terms | Badge uses SoundCloud's official Cloudmark from the [media kit](https://soundcloud.com/company/media-kit/) unchanged, linked to the track on soundcloud.com. |

## AI models

| Model | Used for | Licence | Notes |
|---|---|---|---|
| [UVR_MDXNET_9482](https://github.com/TRvlvr/model_repo/releases/tag/all_public_uvr_models) from [Ultimate Vocal Remover](https://github.com/Anjok07/ultimatevocalremovergui) | Karaoke (Android): separates the vocals on the device | MIT, with credit to UVR and its developers (UVR README) | Bundled, converted for [ncnn](https://github.com/Tencent/ncnn) (BSD-3-Clause) with 16-bit weights and a time axis of 128 instead of 256 frames. Thanks to Anjok07, aufr33 and the UVR community. |

## Vendored code

| Project | Where | Licence | Notes |
|---|---|---|---|
| [Accompanist Lyrics UI](https://github.com/6xingyv/accompanist-lyrics-ui) v2.0.0-rc.4 | Android: `third_party/accompanist-lyrics-ui/` (karaoke renderer of the Enhanced lyrics mode) | Apache-2.0 (`LICENSE` in that folder) | Copied instead of the Maven artifact so Resona's word styles (Fill/Glow/Bounce/Wave/Off) can hook into the draw phase; every change is listed in `RESONA_CHANGES.md` there. The iPad has its own renderer. |

Same file in both repos (`Resona/CREDITS.md`, `Resona-Android/CREDITS.md`).

## App icons

The selectable app icons (Settings › Appearance › App icon) are Resona's own
artwork, generated from `scripts/app-icons/generate.js` in the iPad repo
(Android copy: `ResonaIcons/`). The "Themes" group (Sakura, Retro, Frost, Neon,
Depth, Pixel, Block, Ramadan, Kawaii) takes its ideas from the community
[ArchiveTune Icon Pack](https://github.com/rukamori/IconPack) and redraws them
with the Resona logo and music notes; no files from that pack are included.
The pack itself is licensed CC BY-SA 4.0 (attribution + share-alike); some of
its icons show third-party characters or brands (e.g. Hatsune Miku,
Minecraft), which that licence does not cover. On Android the original
community icons stay available as well (IconPack submodule, listed after
Resona's own icons with their authors and links).
