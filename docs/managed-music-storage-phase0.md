# Managed Music Storage — Phase 0 audit

Answers to ticket §2 against this tree (`justshivv/Opentune` lineage, phone `:app` +
shared `:core`). Runtime relationships, not just file locations.

## Premise corrections (refuted premises)

- **YouTube Request Coordinator: not present.** No coordinator, breaker, lane or permit
  type exists in any module; playback and downloads never consult one. §6's
  "defer when breaker not CLOSED" and §15 case 22 / §16 telemetry therefore cannot be
  satisfied against a coordinator that does not exist. Adaptation: managed acquisition
  goes through an injectable gate in the managed package (single-flight, background),
  which can be bound to a coordinator unchanged when one lands. The §19B question is
  moot until then; note `Downloads` already holds an internal `Semaphore(3)`
  (`Downloads.kt:808`) across entire fetches (`Downloads.kt:603`) — a long-lived
  permit pattern that exists today inside Downloads only.
- **Legacy cache default is 256 MB, not 512 MB** (`songCacheMb`, `AppSettings.kt:978`).
- **No Room / `androidx.sqlite` dependency exists.** Persistence is JSON files
  (`SavedFile`) + SharedPreferences everywhere; the only SQLite is Media3's inside
  `SimpleCache`. D2 is implemented with framework `android.database.sqlite` in a
  dedicated `managed_cache.db` (schema v1; fresh-create + reopen tests, per §19A).
- **"Lossless rendition cache" has no directory.** Renditions are in-memory maps
  (`ExternalStreams.kt:34`); their bytes stream through the same legacy `SimpleCache`
  (`<id>:external:<key>`). Purging the legacy directory (D17) also drops cached FLAC
  bytes; rendition logic is untouched and bytes re-fetch. §13's two clauses conflict;
  D17 wins for the directory.

## Runtime relationships

```text
PlaybackService (core, also compiled into TV/Wear)
  ├── ExoPlayer (main) + Crossfade tail ExoPlayer (second, no listener attached today)
  │     + silent audition/bridge player for quality swaps
  ├── qualitySources factory (PlaybackService.kt:337)
  │     ├── add-on branch: own CacheDataSource(AudioCache) over resolving FLAC
  │     ├── video branch: MergingMediaSource(picture, audio)
  │     └── YouTube branch: Resolving(StartupSelection) wraps the song cache
  │           └── SongSources: CacheDataSource → Chunked → Resolving(resolveTrack)
  │                 → OkHttp(Http.client) with Renewing/HangUp/Refusal wrappers
  ├── StreamResolver: resolve() / resolveUpgrade() / resolveVideo() / ExternalStreams
  ├── AudioCache (SimpleCache, cacheDir/audio) — see consumers below
  ├── warmNeighbours: URL-only resolves (3 Wi-Fi / 2 cellular legacy constants,
  │     superseded by PreloadPlan chance filter); PreloadPlanner CacheWriter writes
  │     100 KB starts into the same cache; MixAnalyzer reads/writes the same cache
  ├── quality upgrade: StartupSelection (startup) + scheduleUpgrade + guardQuality
  └── CastMirror → Cast.mediaFor → CastServer (phone file / proxied stream)

Downloads (custom fetch, shape B — no Media3 DownloadManager)
  └── DownloadWorker: lossless add-on → JioSaavn 320 → StreamResolver.resolveForDownload
        └── all converge on DownloadWorker.fetch (Downloads.kt:743):
            RangedFetch → DownloadAudio.validate → renameTo → DONE publish → lyrics

Persistence
  ├── AppSettings: one kotlinx JSON in SharedPreferences("settings"/"state_v2"),
  │     ignoreUnknownKeys + coerceInputValues = back-compat for old exports
  ├── library.json / history.json / downloads/index.json (filesDir, backup-eligible)
  └── backup rules exclude only credential prefs; noBackupFilesDir is platform-excluded
```

## Answers

| Question | Answer |
|---|---|
| Song cache `SimpleCache`? Built where? | Yes. `AudioCache.get`, `AudioCache.kt:57`, `cacheDir/audio`, LRU evictor + own access index (`filesDir/audio-cache-access.json`). Keyed by video id (`cacheKeyOf`, `MediaItems.kt:115`). |
| Legacy consumers | Main playback chain (`SongSources.kt:54`, `PlaybackService.kt:403`), add-on branch (`:363`), MixAnalyzer (`:710-724`), upgrade bridge (same factory), `preloadHost` CacheWriter (`:2639`), `holdsWhole` gates (`:2627,3360`), `AudioCache.touch/markPlaying/enforceLimit` per transition (`:1643-1651`), error eviction of video keys (`:4051,4073`), Settings UI + per-song "remove from cache". Outside `app/`: none in source, but TV/Wear compile core's service (manifests declare it) — managed init is gated on `Core.init(phone)` so TV/Wear behaviour is unchanged. |
| Seek/replay dependence | Implicit only: seeks are plain `player.seekTo`; misses go to network. RAM load control already holds a 30 s back buffer (`PlaybackService.kt:501,4288`); D17 raises it to 5 min. Offline seek-back beyond buffer is covered by Downloads/managed files, never guaranteed by a bounded buffer (§19D). |
| Exact URL/format now playing | `resolve()` returns a bare URL; the rich `Stream(url,kbps,mime)` is private. `served`/`upgradeInfo` maps hold it — new `StreamResolver.playingSnapshot()` exposes it with headers + `clen`. |
| Downloads shape/seam | (B) custom fetch. Seam: intercept at the top of the `songsAtOnce.withPermit` block / inside `fetch()` (`Downloads.kt:603,743`), before lossless/JioSaavn/YouTube branch selection; existing validate+rename+DONE+lyrics stay untouched. |
| Already-downloaded check | `Downloads.fileFor` (DONE + non-empty file). Size-equality + `DownloadAudio.validate` added by managed code for D12. |
| Other audio stores | Legacy `cacheDir/audio`; Downloads `filesDir/downloads/`; video loops `cacheDir/video-loops` (own SimpleCache, not music); Telegram `noBackupFilesDir/telegram/`; Coil images. Lossless has no store of its own (above). |
| Crossfade | Two players; tail audible during BLENDING (`Crossfade.kt:588`); tracker attaches to the tail at creation, the main tracker otherwise. |
| Speed/pitch | `PlaybackParameters` via Sonic (`SoundEffects.kt:35`); no parameters listener in main player today — tracker adds one (§19F). |
| Video mode | URI flags `?video=1` / `?video=only`; service state `videoModeSongId`. D20 exclusion reads the URI flags at the qualifying instant. |
| Existing 30 s rule | `trackListening` (`PlaybackService.kt:1973`) uses wall-clock-while-playing; wrong at ≠1× speed and on seeks. New tracker is segment-based and separate. |

## Storage inventory (exit artifact)

See table above. New managed store: `noBackupFilesDir/managed_music/{tmp,files}` +
`noBackupFilesDir/managed_cache.db`, excluded from backup by platform definition.
