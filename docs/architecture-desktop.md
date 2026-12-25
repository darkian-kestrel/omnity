# Desktop architecture

How the desktop app (`:desktop`) is put together and how it shares code with the phone, TV and watch apps. The upgrade plan is in [desktop-upgrade-plan.md](desktop-upgrade-plan.md); security is in [security.md](security.md).

## Modules

| Module | Plugin | What it holds |
|---|---|---|
| `:shared` | Kotlin Multiplatform, `jvm` target | Code every app runs unchanged, as a built module: song and album models, lyrics parsing and every lyrics source, album matching, the YouTube Music client and parser, settings, history, Subsonic, the add-on protocol, the Listen Together and Connect protocols, translations (`i18n/Tr`), and the interface pieces every app reaches for alike (page motion, the player's icons, `Text`/`Icon`). Its Compose, Ktor/OkHttp and other runtime libraries are `compileOnly`: each app supplies its own at run time. |
| `:shared-ui` | Kotlin Multiplatform, `jvm` target | The interface pieces only the phone and desktop draw the same (the dock and side rail, the player's buttons, tips), on top of `:shared`. Only `:app` and `:desktop` depend on it: it reaches for the phone's glass, haptics and the rest, which the TV and watch apps neither draw nor supply, so it must not ride into them through `:core`. |
| `:platform-api` | Kotlin/JVM | Compile-time declarations of the platform pieces `:shared` reaches for: the few `android.*` classes it touches, core's `BuildConfig`, and the phone-only interface pieces (glass, haptics, the Material look's transport and echo clock) with the phone's signatures. `:shared` depends on it with `compileOnly`, so none of it ships: the phone apps supply the real classes, the desktop its stand-ins under `desktop/src/shim/`, with matching signatures. |
| `:core` | Android library | What only the Android apps share: downloads, the local library, stream resolution, the player service, casting. Depends on `:shared` with `api`, so the apps see its types. |
| `:app`, `:tv`, `:wear` | Android application | The phone, TV and watch apps, on top of `:core`. |
| `:desktop` | Kotlin/JVM with Compose Multiplatform | The desktop app. Depends on `:shared` directly, and compiles no other module's sources. |

### How the sharing works

There is one copy of the shared code, in `:shared`, built once and consumed by `:core` (for the phone, TV and watch) and by `:desktop`; the phone-and-desktop interface pieces are one copy in `:shared-ui`, consumed by `:app` and `:desktop` only. Nothing is compiled from another module's source folder.

What the shared code needs from the platform beyond the JDK is declared in `:platform-api` and depended on with `compileOnly`, so it is never packaged: the `android.*` classes it touches (`Context`, `SharedPreferences`, connectivity, audio device kinds, `Log`, `Base64`, `Build`, clocks), core's `BuildConfig` (fields read at run time, never folded from the stub), and the phone's interface pieces it calls (glass and its backdrop/lens, haptics, whether the Material look is on, its transport buttons, the echo clock, the cover flight's dismiss, whether the app is on screen, the downloaded-lyrics, local-music, podcast and stream-session hooks, and the library's artist-credit book). The phone implements those in `:app`/`:core`; the desktop stands them in under `desktop/src/shim/`, in files named for their phone counterparts so the call facades match. `BuildConfig.VERSION.SDK_INT`-style constants that differ between the stub and a phone are never constant-folded (the stubs set them in a static block).

Two pieces are shared by composition rather than by stub:

- The room's types (`Room`, `Phase`, `ChatLine`, `VoiceClip`, `Control`, in `data/together/RoomTypes.kt`) are top-level in `:shared`; `Together` in `:core` and the desktop's stand-in hold the running room only.
- A local file's enriched lyrics reach the shared lyrics lookup through `LyricsRepository.localLyrics`, which the phone sets at start-up to its metadata store; the desktop leaves it null.

Compose is the same story, with one version rule: `:shared` compiles (`compileOnly`) against AndroidX Compose of the apps' generation (the `jvmstubs` artifacts of BOM 2026.03.01: Compose 1.10.6, Material3 1.4.0), not the desktop's CMP 1.12.2 libraries, because code compiled against the newer libraries calls classes the phone's older AndroidX runtime does not have — and CMP's older library lines are not the same generation as their AndroidX counterparts either, so they cannot be pinned down by number. The desktop's newer CMP runtime keeps these older APIs. Platform-actual Compose APIs are boundary pieces like the rest: the `WindowInsets` companion getters (`navigationBars`, `safeDrawing`) live in different file classes on each platform, so the shared chrome calls `navigationBarsBottomPadding()`/`safeDrawingOnly()` from platform-api instead, implemented per platform. The shared dock's icons are Material icons on both, so they no longer need the phone's drawable resources.

The files are in `jvmMain`, not `commonMain`, because they still use `java.util.Locale`, `java.security` and `javax.crypto`. They move to `commonMain` once those uses are replaced. That only matters if a non-JVM target (iOS, the web) starts using them.

## Desktop app layout

All under `desktop/src/main/kotlin/com/darkian/omnity/desktop/`.

| Area | Files |
|---|---|
| Start-up | `Main.kt`: logging, crash log, vault, renderer choice, shared services, then the window. |
| Window | `DesktopWindow.kt`, `WindowsFrame.kt`, `Chrome.kt`, `Shell.kt` |
| Pages | `DesktopApp.kt` (the root), `Pages.kt`, `PageStack.kt`, `PageKit.kt`, `HomeLibrary.kt`, `ArtistView.kt`, `Playlists.kt`, `SettingsPage.kt` |
| Playback | `Player.kt`, `AudioBus.kt`, `FfmpegEngine.kt`, `FlacEngine.kt`, `NativeAudio.kt`, `Loudness.kt`, `Streams.kt`, `Relay.kt`, `AudioDevices.kt`, and `desktop/native/otaudio.c` |
| Sign-ins and secrets | `SecretVault.kt`, `KeyBackends.kt`, `VaultUi.kt`, `Account.kt`, `LastFmDesktop.kt` |
| Services | `DesktopServices.kt` (logging setup, update check, opt-in install count), `DiscordPresence.kt`, `Addons.kt`, `ListenTogether.kt` |
| Diagnostics | `CrashLog` in `Main.kt` |

### Playback

```
source ─► FfmpegEngine (decode, resample to the device rate, EQ/speed filters) ─► Voice ─┐
source ─► FfmpegEngine ─► Voice (queued: the next song) ────────────────────────────────┤
                                                                                         ▼
                               AudioBus mixer thread: sum voices in float, crossfade ramps,
                               loudness gain, master volume, soft limit ─► BusDevice
                                                                             │
                     NativeBusDevice (otaudio ► miniaudio ► WASAPI / Core Audio / PulseAudio / ALSA)
                     or JavaSoundBusDevice where otaudio won't load

add-on FLAC with "Bit-perfect lossless" on ─► FlacEngine (jflac) ─► NativePcmOut, the file's own format,
                                                                    exclusive where the system allows
```

- **otaudio** (`desktop/native/otaudio.c`) is a small C library on miniaudio (`third_party/miniaudio`): a playback device with a ring buffer in front of it. Kotlin writes into the ring through JNA and never runs on the audio thread. The `nativeAudio` Gradle task builds it with the system's C compiler (cc, or MinGW's gcc on Windows) into the resources under JNA's platform folder. Without a compiler a local build still works and plays through Java Sound; on CI a missing compiler fails the build.
- **The bus** opens the device once, at the device's own rate, shared. Every song is decoded by FFmpeg into a voice at that rate, so any song can follow any other.
- **Gapless**: about 30 seconds before the end, `Player.tick` decodes the next song into a queued voice and chains it. The mixer starts it on the sample after the last one of the song before, inside the same 10 ms chunk.
- **Crossfade** (Settings → Playback): the fade is scheduled on the frame where it should begin, and the next song shows in the app when it starts coming in. Equal-power curves.
- **Loudness**: YouTube's `loudnessDb` from the player response, applied as the voice's gain, with the phone's formula and levels. A soft limiter above 0.95 keeps boosts from clipping. Below it, samples pass unchanged.
- **Bit-perfect lossless** (off by default): an add-on's FLAC skips the bus. The bus gives the device up, and the FLAC opens it at the file's rate and depth: exclusive on WASAPI and ALSA, shared elsewhere. No EQ, crossfade or levelling applies to it, and it isn't made ready ahead, so there's a short gap into and out of it.
- **Tests** run on miniaudio's silent backend (`-Domnity.audio=null`), which plays in real time to nothing. `CaptureDevice` stands in for the bus's device where a test needs to look at the samples.

### The system around it

- **Media controls** (`MediaControls.kt`) follow the player and drive one backend per system:
  - Windows: `desktop/native/otmedia_win.c`, System Media Transport Controls for the app's window (the media flyout, the lock screen, the keyboard's media keys), with cover art and a seekable timeline. The WinRT interfaces are called through their vtables by slot. Slot numbers and interface ids come from Windows' metadata as Wine's `windows.media.idl` records it, and the two event handlers' ids are the computed parameterized-interface ids.
  - macOS: `desktop/native/otmedia_mac.m`, `MPNowPlayingInfoCenter` and `MPRemoteCommandCenter`.
  - Linux: `Mpris.kt`, MPRIS on the session bus as `org.mpris.MediaPlayer2.omnity`, through dbus-java. It's what GNOME, KDE, other panels and playerctl read.
- **One instance** (`SingleInstance.kt`): the first start locks `~/.omnity/instance.lock` and listens on the loopback address. A second start hands its arguments to the first, with the token from `instance.json`, and quits.
- **omnity:// links** (`DeepLinks.kt`): `song/<id>`, `album/<MPREb_…>`, `artist/<UC…>`, `playlist/<PL…>` and `together/<code>`. Each id is checked against its pattern. The app registers itself for the scheme per user, pointing at wherever it runs from: HKCU on Windows, a `.desktop` entry plus `xdg-mime` on Linux. On macOS the `Info.plist` claims the scheme and links arrive as Apple Events.
- **Tray**: the song playing, play/pause, next, previous, show and quit.

### What starts, in order

1. `SingleInstance.claim()`: a second start hands over its link and stops here.
2. `Logging.install()`: SLF4J's simple logger writes to standard error.
3. `CrashLog`: uncaught exceptions go to `crash.log`. Standard output and error are copied to `desktop.log`, with the previous run kept as `desktop.log.1`. A watchdog logs the window thread when it stalls.
4. `WindowsFrame.chooseRenderer()`: on Windows, the renderer for this start.
5. Links from this start's arguments, link registration, media controls (which wait for the window).
6. `SecretVault.start()`: finds or makes the key the sign-ins are sealed with. See [security.md](security.md).
7. Settings, Subsonic, the remote configuration, the YouTube Music account, the account library.
8. `Updates.start()` and `DesktopUsage.start()`.
9. Listen Together, lyrics translation, Discord, then the window.

### Files on disk

Everything is under `~/.omnity/`:

| File | What | Sealed by the vault |
|---|---|---|
| `prefs/account.properties` | YouTube Music cookies and profiles | yes |
| `prefs/subsonic.properties` | Subsonic server, user, token and salt | yes |
| `lastfm.json` | Last.fm session and the queue of scrobbles | yes |
| `addon-device.json` | the add-on device key and its session | yes |
| `vault.key` | Windows only: the vault key, encrypted with DPAPI | n/a |
| `vault-choice` | where there's no keyring: the listener's choice | no, holds no secret |
| `instance.lock`, `instance.json` | the running instance's lock, and its loopback port and token (owner-only) | no, but the token is read by this user only |
| `prefs/*.properties` (others), `window.json`, `discord.json`, `sources.json` | settings | no |
| `library.db` | the local library (SQLite) | no |
| `desktop.log`, `desktop.log.1`, `crash.log` | logs | no |

## Packaging

`compose.desktop.application.nativeDistributions` in `desktop/build.gradle.kts` makes the MSI, EXE, DMG, DEB and RPM with jpackage. CI wraps the app image into an AppImage (`desktop/packaging/appimage.sh`) and a Windows portable zip.

`.github/workflows/desktop-release.yml` builds them for a release, names them for its tag, signs them where the signing secrets are set, writes a `.sha256` beside each file, and attaches them all to the release. A last job collects the checksums into `Omnity-Classic-<tag>-desktop-SHA256SUMS.txt`. The signing secrets are listed in [security.md](security.md).
