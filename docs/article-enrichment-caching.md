# Article experience, metadata enrichment & intelligent caching — reconnaissance

Findings that pin where each part of the ticket lands (all paths relative to repo root).

## Articles (`core/.../data/articles/`, `app/.../ui/articles/`)

- Model/persistence: `Article`/`ArticleFeed` (`ArticleModels.kt`), one JSON file
  `filesDir/articles.json` via `ArticleStore` (no Room anywhere in Omnity); `read`/`bookmarked`
  already persisted and preserved across refresh (`ArticleSync.staged`).
- Parsing: `RssParser` (XmlPullParser; RSS/Atom/RDF + JSON Feed). Image extraction order:
  `media:thumbnail` → enclosure → Atom image link → first `<img src>` in body. Gaps:
  `media:content` collides with the `content:encoded` branch, no `srcset`/`data-src`/
  protocol-relative handling, and `staged()` dropped image-only changes — a bad/missing
  `imageUrl` written once never healed.
- Rendering: native Compose blocks from `ArticleContent.linearize` (no WebView in the reader).
  List thumbnails were 72dp through the shared `Artwork` (`ui/components/Components.kt`), which
  conflates loading and error (same placeholder), never retries, and binds no decode size —
  a slow host timing out on the shared OkHttp client (20s/30s) left a sticky Coil `Error`
  placeholder until the row left composition. That is the "permanently text-only" cause,
  compounded by the unhealed `imageUrl`.
- Read state exists (`Article.read`, set on open) but had no visual effect in the list.
- Links: `ArticleContent.collect` keeps absolute http(s) `href`s as `ArticleRun.link`, and the
  reader annotates them `LinkAnnotation.Clickable` — but the app `Text`
  (`ui/theme/AppText.kt`) rebuilt the `AnnotatedString` from text+spanStyles+paragraphStyles,
  dropping `linkAnnotations`. Artist links survive only because `MarqueeText` opts out via
  `LocalTextDirectionHandled`. Links also had no colour/underline styling, and
  mailto:/tel:/fragment hrefs were filtered out at collection.
- Images are never downloaded by Omnity itself: Coil's shared 100 MB disk cache only.

## Local music, lyrics, artwork (`core/.../data/local|lyrics|covers|metadata/`)

- Local songs: MediaStore (`LocalMusic`, `videoId="local:<id>"`, album-art content:// URI even
  when empty) and picked-folder SAF (`MusicFolder`, embedded picture extracted to
  `filesDir/music-folder-art/`). No embedded-lyrics or sidecar `.lrc` reading exists.
- Lyrics: `LyricsRepository` already answers for non-YouTube ids (LRCLIB, lrc.red, Paxsenix,
  LyricsPlus, Better Lyrics, KuGou, NetEase — all title/artist/duration based; YouTube-only
  sources self-disable). Results are `Lyrics.Synced`/`Plain` via the shared `LrcParser`
  (line tags, enhanced word tags, offset), highlighted by elapsed playback time in the UI
  (`LyricsClock`/`LyricsView`) — the ticket's "reuse, don't re-engineer sync" constraint.
  Found lyrics persist in `LyricsDisk` (`filesDir/lyrics-cache/`, keyed by video id + duration
  + sources). `PlayerViewModel.watchLyrics` already drives this for local songs while the UI
  lives.
- Artwork: `AlbumCovers.coverFor` (Apple → Deezer → MusicBrainz/CoverArtArchive, strict
  title/artist/duration ±3s, firm "none" cached in `album-covers-v3.json`) already skips local
  songs with real embedded art — but `PlayerViewModel` gates it on `AppOnScreen`, so
  screen-off plays never enrich. Durable copies live in `LibraryArtwork`
  (`filesDir/library-artwork/`, its own 200 MB LRU).
- Providers are keyless and already used: LRCLIB, iTunes Search (`AppleTrackMetadata`), Deezer,
  MusicBrainz (1 req/1.1s gate). No new dependency is needed for enrichment.
- On-play hook that runs screen-off: `PlaybackService.onMediaItemTransition`
  (`core/.../playback/PlaybackService.kt`), with an existing in-place `replaceMediaItem`
  metadata-patch pattern (`refreshArtistCredit`/`withTrackArtistCredit`).

## Music cache (`core/.../playback/AudioCache.kt`)

Media3 `SimpleCache` + `LeastRecentlyUsedCacheEvictor` already provide LRU eviction with
(Media3-internal) access timestamps persisted in its own DB, keyed by video id so no duplicate
entries. Gaps vs the ticket: default was 512 MB (ticket: 256 MB), no app-visible per-song
last-access/accounting beyond total `cacheSpace`, no explicit protection for the currently
playing/writing entry beyond Media3's in-use span locking, and oversize/incomplete handling
is Media3's (partial spans resume; `holdsWhole` gates offline use). The milestone extends
this cache rather than replacing it.

## Settings / persistence conventions

`AppSettings` (`LibrarySettings` in SharedPreferences JSON, new fields migrate by default),
per-store `SavedFile` JSON in `filesDir` with debounced atomic writes, `Core.init` wiring,
house coroutine scopes (`SupervisorJob + Dispatchers.IO` per store). No Room/DataStore.

## Limitations worth knowing

- Enrichment identification is metadata-only (no fingerprinting, per ticket): songs whose
  tags are generic filenames ("Audio1234", "Track 01", …) are deliberately skipped rather
  than risk wrong lyrics/artwork.
- Lyrics/artwork providers can simply have nothing for a given local file; that resolves to
  "firm none" (artwork) / 14-day recheck (lyrics), not an error.
- Article images are cached on read (M4): an article never opened keeps only its text and
  remote image URLs, per the ticket ("when an article is read").
