# Local audio metadata enrichment

## Reconnaissance

- `LocalMusic` scans MediaStore using its existing audio permission, reads title, artist,
  album, duration and album-art URI, and gives the playback service a stable
  `local:<MediaStore id>` identifier. It does not read lyrics or write metadata.
- `MusicFolder` scans a folder the user selects with SAF. Its persisted permission is
  currently read-only. It uses `MediaMetadataRetriever` for title, artist, album, duration
  and embedded picture; scan metadata is cached in `music-folder-tags.json` against the
  document URI, modified time and size. Embedded lyrics are not read.
- `PlaybackService.onMediaItemTransition` starts `LocalMetadataEnricher` after playback
  has begun and the duration is known. A per-file in-flight set prevents duplicate work.
  The worker currently requires both a usable title and artist, searches existing lyrics
  providers and `AlbumCovers`, and emits an update to refresh the player. It does not
  retrieve canonical artist/title/album metadata or write tags. Negative answers are kept
  in `local-enrichment.json` for retry backoff.
- `LyricsRepository` supports line-synced LRC, enhanced word-synced LRC, and plain text.
  `LyricsView` highlights against elapsed playback time through `LyricsClock`; manual
  per-track offsets already live in `AppSettings.lyrics.offsets`, are applied at display
  time, and can be reset without changing audio position. The current line action is a
  long-press when lyric-card selection is unavailable; a tap seeks.
- `LyricsDisk` is a bounded cache, not primary persistence. `AppSettings` is persistent
  application data and is not cleared with temporary artwork/lyrics caches. `LibraryArtwork`
  is a durable bounded artwork copy, but it is not embedded in the original file.
- Existing metadata sources include Apple Search, Deezer, and MusicBrainz/Cover Art
  Archive. Apple search provides track, artist, album, duration and artwork candidates;
  its documented promotional-content terms restrict how returned artwork can be cached or
  reused. MusicBrainz requires a meaningful User-Agent and averages one request per second.
  Deezer's developer terms grant API access for application development but contain
  restrictions that need review for the app's distribution/use. No paid service is required.
- Android MediaStore rows are not freely writable on modern Android. SAF documents can
  only be written when the picker granted a write permission. A safe writer therefore needs
  to stage a file, modify and validate the staged copy, then request/obtain write access and
  replace the original while retaining a rollback copy. Playback must not read a file while
  it is being replaced.

## Smallest architecture changes

1. Add a pure filename parser that generates title/artist hypotheses without mutating the
   filename. Merge those hypotheses with embedded tags and actual duration.
2. Add normalized candidate providers and score title, artist and duration before enrichment.
   Keep existing lyrics and artwork repositories as field-level consumers.
3. Add a persistent per-file enrichment record for successful fields, match provenance,
   confidence, failure kind and retry timing. Keep downloaded resources in their existing
   caches.
4. Add a format-aware tag writer behind a storage adapter. SAF writes use the existing
   persisted folder grant; MediaStore writes use Android's recoverable write approval.
   Keep a verified staging copy and rollback data until replacement succeeds.
5. Reuse `lyrics.offsets` for manual alignment; make tapping a timed line set its offset,
   retain the existing original lyrics, and keep the existing reset action.

## Provider and format constraints

- Do not use search-result HTML scraping or audio fingerprinting. Candidate misses and
  provider failures must remain distinct so transient network errors do not become permanent
  negative matches.
- MusicBrainz is open metadata and already has an app-wide request gate. Keep it at or below
  one request per second with a descriptive User-Agent.
- Apple Search documents an approximately 20 calls/minute limit and restrictions on artwork
  being saved/cached outside its promotional use. Do not use Apple artwork as a permanent tag
  unless the use is confirmed to comply with those terms.
- The existing platform tag reader is not a tag writer. Investigate the Android-compatible
  Jaudiotagger fork or a maintained alternative before adding a dependency; verify the exact
  LGPL obligations and format support. Unsupported formats must retain metadata in persistent
  app data and report that the file itself could not be tagged.

## Progress

- Reconnaissance and architecture boundaries recorded.
- Phase A implementation: filename parsing emits both artist/title orientations as hypotheses;
  generic filenames are rejected; MusicBrainz and Apple candidates are normalized and scored
  against title, artist, album and duration. A match is retained only above the confidence
  threshold and outside the ambiguity margin.
- Phase B implementation: the current background enricher can identify title-only files,
  continues to use the existing lyrics and artwork repositories, and records field-specific
  retries. Persistent canonical fields, provider identity/confidence, lyrics and artwork status
  live in app-private `local-metadata.json`; transient downloaded assets remain in existing
  caches. Playback receives metadata updates asynchronously.
- Phase E implementation: a single tap on a timed line aligns it to the current playhead using
  the existing `AppSettings.lyrics.offsets`; double-tap retains seeking and long-press retains
  line selection. The existing reset action remains available.
- Phase D implementation: `AudioMetadataTagger` inspects existing tags, stages a copy in app
  cache, fills only missing title/artist/album fields, validates parsed tags and audio properties,
  and retains a rollback copy during replacement. The player waits until playback moves off the
  file before it offers the staged update. MediaStore writes use Android's approval UI; Android
  10 uses its recoverable write intent; older Android requests the legacy write permission. SAF
  folder selection now offers a clear read-only vs tag-writing choice and checks the persisted
  grant before writing. Successful replacement is read back and validated before the record is
  marked tagged; failures retain a specific status. The original filename is unchanged.
- Writer limitation: replacement writes through the provider's output stream, which is not an
  atomic rename. A synced transaction journal restores the private backup on the next startup if
  the provider still grants write access; if it does not, the backup and journal remain for
  recovery and the file is not marked successfully tagged.
- Retrieved lyrics and matched artwork are embedded for the user's personal local library when
  the format supports them. Omnity does not redistribute the resulting audio files. LRCLIB,
  Apple, and Cover Art Archive terms still apply to use of their returned content; this personal
  library behavior is not a claim that those providers grant redistribution rights.
- Local Gradle verification was stopped at the user's request to avoid installing the missing
  SDK components. Earlier attempts did not reach Kotlin compilation: the pinned NDK was
  incomplete, SDK platform 37 was missing, and platform 36 is insufficient because an existing
  dependency requires API 37. CI should run the new tests and compile targets.

## Current implementation status

- `LocalMetadataEnricher` reads embedded fields before searching, combines them with filename
  hypotheses, and accepts only validated MusicBrainz/Apple candidates. The on-play worker keeps
  playback independent, retrieves missing lyrics and artwork independently, deduplicates jobs,
  and persists provider status, confidence, metadata, lyrics, and artwork URLs in app-private data.
- Local library rescans overlay durable fallback title, artist, album, and artwork URL when file
  tags are missing or the format cannot be tagged. The file's original name is unchanged.
- `AudioMetadataTagger` writes missing canonical text tags, lyrics, and artwork to a staged copy, validates tags and
  audio properties, and retains a synced rollback copy plus a transaction journal until the
  replacement is verified. Startup restores a document left mid-write after process death.
  MediaStore and SAF continue to require their respective user-granted write access.
- Lyric lines are selectable for manual synchronization. A tap persists the selected line's
  constant offset per stable local recording ID and resets the existing lyric clock immediately;
  audio playback is unchanged. The existing reset action removes the manual offset.
- Retrieved lyrics and artwork are also retained in Omnity's persistent application stores as
  fallbacks. Successful file writes embed them for the user's personal local library; no sharing
  or redistribution of the modified files is part of this feature.
- Local compilation was not run, at the user's request.

## Licensing and platform references

- [MusicBrainz API](https://musicbrainz.org/doc/MusicBrainz_API) asks clients to stay at or
  below one request per second and identify themselves with a meaningful User-Agent; its
  [API FAQ](https://musicbrainz.org/doc/MusicBrainz_API/FAQ) describes the service as free for
  non-commercial use.
- [Apple Search API terms](https://performance-partners.apple.com/search-api) limit promotional
  assets such as artwork to promoting Apple content; this feature is intended for personal local
  library use, not redistribution.
- [LRCLIB terms](https://lrclib.net/terms) say returned lyrics may be third-party content,
  inaccurate, incomplete or protected by copyright; users remain responsible for applicable rights.
- [Cover Art Archive guidance](https://musicbrainz.org/doc/Cover_Art) notes that artwork can
  remain subject to copyright and other legal restrictions; presence in CAA is not blanket
  permission to embed or redistribute it.
- The Android-compatible [Jaudiotagger fork](https://github.com/Adonai/jaudiotagger-android)
  is LGPL-2.1; its inclusion requires the corresponding notice/source-access obligations to be
  handled before a release. Supported extensions must still be verified against real files.
- Android requires user approval for many shared-file mutations through
  [MediaStore write requests](https://developer.android.com/reference/android/provider/MediaStore#createWriteRequest(android.content.ContentResolver,%20java.util.Collection));
  a [SAF tree grant](https://developer.android.com/reference/android/content/Intent#ACTION_OPEN_DOCUMENT_TREE)
  must carry write access to support edits.
