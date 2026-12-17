# FreeWave — Chunked Implementation Blueprint (Verified 2026 Architecture)

> **100% Free, Zero-Backend Architecture:** All playback, DSP/EQ, playlist matching, lyrics fetching, and offline caching run **on-device**. Distribution is via GitHub Releases / sideloading (APK).

## Verified 2026 Tech Stack (AGP 9.1.1 + Built-in Kotlin + SDK 37)
| Layer | Verified Choice | Notes |
| :--- | :--- | :--- |
| **Build Toolchain** | Gradle `9.3.1`, AGP `9.1.1`, Built-in Kotlin (`2.3.20`), KSP `2.3.6`, Java `17` + `desugar_jdk_libs:2.1.4` | Uses AGP 9.1 built-in Kotlin (required by `Haze 2.2.0` / Compose `1.12.1` / OkHttp `5.5.1` targeting API 37); desugaring required for `NewPipeExtractor` at `minSdk 28`. |
| **UI & Liquid Glass** | Compose BOM `2026.04.01`, Material 3, **Haze `2.2.0`** (`haze`, `haze-blur`, `haze-blur-materials`, `haze-glass`), `Palette` API | Real-time refraction & blur via `hazeGlass` / `hazeBlur` on API 31+ with clean frosted fallback on API 28–30; custom AGSL `RuntimeShader` (API 33+) on Now Playing. |
| **DI & Persistence** | Hilt `2.61` (`com.google.dagger.hilt.android`), Room `2.8.5`, DataStore `1.1.1` | KSP `2.3.6` compilation across Hilt + Room. |
| **Playback & Cache** | AndroidX Media3 `1.11.1` (`media3-exoplayer`, `media3-session`, `media3-ui`, `media3-ui-compose`, `media3-datasource-okhttp`) | Uses `ResolvingDataSource` so signed YTM URLs never expire in long queues; separate directories for `SimpleCache` (LRU) vs `DownloadManager` (`NoOpCacheEvictor`). |
| **Extraction & Network** | Ktor `3.6.2` (`OkHttp` engine) + `NewPipeExtractor v0.27.0` (JitPack) + WebView `poToken` helper | Hybrid `WEB_REMIX` metadata + multi-client (`ANDROID_VR`/`TVHTML5`) & NewPipe deciphering. |
| **Audio DSP / Frequencies** | Custom ExoPlayer `BaseAudioProcessor` (Mid-Side Stereo Widener + Crossfeed) + `DynamicsProcessing` (API 28+) + `SilenceSkippingAudioProcessor` + API 33+ `Spatializer` hook | Solves the critical stereo limitation: Android's system `Spatializer` only processes multichannel/Atmos tracks, whereas YouTube Music streams 2-channel stereo. |

---

## Chunked Build Plan (19 Focused Chunks — Chunks 1–6 Done, Chunks 7–19 `<= 30 min` Each)

Each chunk is sized to be built, compiled, and verified independently without hitting context or build limits.

### Chunk 1: Project Scaffold, Permissions & Real Liquid Glass Shell *(Completed & Compiled)*
- **Gradle & Version Catalog:** `libs.versions.toml` pinned to verified compiled versions (`AGP 9.1.1`, Gradle `9.3.1`, Kotlin `2.3.20` via AGP built-in Kotlin, `KSP 2.3.6`, `Hilt 2.61`, `Media3 1.11.1`, `Room 2.8.5`, `Ktor 3.6.2`, `Haze 2.2.0`), `compileSdk = 37`, `targetSdk = 36`, `minSdk = 28`.
- **Repositories & Desugaring:** `jitpack.io` added in `settings.gradle.kts` (for `NewPipeExtractor` in Chunk 5) + `isCoreLibraryDesugaringEnabled = true` in `app/build.gradle.kts`.
- **Manifest Permissions:** Include `INTERNET`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS` (required for `DynamicsProcessing`), `POST_NOTIFICATIONS` (required on Android 13+ for Media3 player/download notifications), and `READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE (maxSdk 32)`.
- **Theme & Navigation Shell:** AMOLED Black theme, dynamic Material 3 colors, `HazeState` + `.hazeSource()` / `.hazeGlass()` floating `MiniPlayerBar` (with full-bleed `NavHost` + screen `contentPadding` and `FreeWaveShellPreview`), and `NavigationBar`.
- **Done when:** Project structure and Gradle configuration are complete and `./gradlew assembleDebug` succeeds (`app-debug.apk` built).

### Chunk 2: Local Database (Room) & Settings (DataStore)
- **Room Schema (`Room 2.8.5`):**
  - `TrackEntity` (`id`, `source` [`YTM` | `LOCAL`], `ytmVideoId`, `localUri`, `spotifyId`, `title`, `artist`, `album`, `durationMs`, `artworkUrl`, `loudnessDb`, `isLiked`, `addedAt`)
  - `PlaylistEntity` (`id`, `name`, `source` [`LOCAL` | `YTM` | `SPOTIFY_IMPORT`], `externalId`, `artworkUrl`, `syncedAt`)
  - `PlaylistTrackCrossRef` (ordered track position inside playlists)
  - `EqPresetEntity` (`id`, `name`, `isBuiltIn`, `preAmpDb`, `bandGainsJson`, `stereoWidth`, `crossfeedLevel`, `compressorEnabled`, `spatialProfile`)
  - `SearchHistoryEntity` & `PlayHistoryEntity`
- **DataStore Preferences:** Streaming quality (`AUTO` / `HIGH` / `LOW`), crossfade ms, skip silence toggle, ReplayGain/LUFS target, active EQ preset ID, AMOLED toggle, `OfflineOnly` mode.
- **Done when:** Room DAOs + repositories compile and JVM unit tests verify CRUD + ordered playlist queries.

### Chunk 3: Media3 Playback Engine, Cache Isolation & Background Service *(Completed & Verified on Device)*
- **`PlaybackService` (`MediaSessionService`) & Rich Notification:** `FreeWaveMediaNotificationProvider` (`DefaultMediaNotificationProvider`) with custom app small icon, Shuffle/Repeat `CommandButton` custom actions, Next/Previous/Play-Pause lock-screen & shade controls, `FreeWaveBitmapLoader` (embedded cover art extraction + procedural obsidian-wave cover art fallback), periodic position updates for Android 13–16 wavy/system media progress bars, headset button handling, and foreground service lifecycle.
- **Lazy Stream Resolution (`ResolvingDataSource`):** Resolves `ytm://VIDEO_ID` URIs just-in-time before ExoPlayer buffers/plays so 6-hour signed YouTube URLs never go stale in a long queue.
- **Cache vs. Download Isolation:**
  - `streamCache` directory: `SimpleCache` + `LeastRecentlyUsedCacheEvictor` (configurable max MB)
  - `downloadsCache` directory: separate `SimpleCache` + `NoOpCacheEvictor` driven by Media3 `DownloadManager` & `DownloadService` (prevents offline downloads from ever being evicted by stream cache).
- **Queue Controller, Custom Sleep Timer & Motion Playing UI:** Shuffle, Repeat (`OFF`/`ONE`/`ALL`), Play Next, Add to Queue, Coroutine countdown Sleep Timer with quick presets + **Custom Duration picker** (minutes/seconds & end-of-track) + smooth fade-out, Dynamic-Island-inspired `MiniPlayerBar` & `NowPlayingSheetContent` featuring album artwork thumbnails, live animated equalizer bars, circular sleep timer countdown ring, and an interactive **Animated Waveform Progress Scrubber**.
- **Done when:** App plays local audio in the background with rich artwork Media3 notification, lock-screen metadata, working Play/Pause/Seek/Skip/Shuffle/Repeat/Custom Sleep Timer controls, and animated in-app playback motion UI.

### Chunk 4: Audio DSP & Frequency Switcher ("Dolby / Spatial / 15-Band EQ") *(Completed & Verified on Device)*
- **Custom Stereo Spatial Engine (`BaseAudioProcessor` on PCM float/16-bit buffers):**
  - **Mid-Side (M/S) Matrix (`M = (L+R)/2`, `S = (L-R)/2`):** Adjustable stereo width (`0%` Mono -> `100%` Natural -> `165%` Wide/Surround) — delivers deterministic spatial soundstage on **all 2-channel YouTube Music stereo streams** across every phone.
  - **Binaural Headphone Crossfeed & Subtle Early Reflections:** Reduces headphone fatigue and creates speaker-like room depth.
- **15-Band Parametric EQ & Dynamics (`DynamicsProcessing`, API 28+):**
  - Attached safely via `AnalyticsListener.onAudioSessionId` (with OEM fallback guard + proper `.release()` lifecycle).
  - 15-band EQ (`25 Hz` to `16 kHz`), Pre-amp gain, 3-band MBC dynamic compressor, and Output Limiter (prevents digital clipping during heavy bass boosts).
  - **Built-in Sound Profiles:** *Flat / Reference*, *Dolby-Style Spatial* (M/S widen + crossfeed + warm V-curve + MBC), *Deep Bass*, *Vocal Clarity*, *Concert Hall*, *Night Mode* (tight dynamic range).
  - **AutoEQ `.txt` Importer:** Parses standard AutoEQ `GraphicEQ:` and parametric `Filter:` headphone correction profiles.
- **Media3 Audio Hooks:** `SilenceSkippingAudioProcessor`, ReplayGain/LUFS pre-gain normalization, and smooth dual-player / volume-ramp Crossfade (`0s–12s`).
- **System `Spatializer` Hook (API 33+):** Exposes hardware Spatializer toggle/status when playing multichannel local files or compatible spatial earbuds.
- **Interactive UI Sheet & Audio-Reactive Spectrum Feed:** Live draggable 15-band EQ curve, one-tap Frequency/Profile switcher pills, AutoEQ file picker, and real-time multi-band PCM magnitude `StateFlow` feeding the Now Playing & Mini-Player animated equalizer/waveform bars with actual bass/mid/treble energy.
- **Done when:** Switching profiles and dragging any of the 15 frequency bands audibly alters live playback without clipping or session-ID leaks.

### Chunk 5: Hybrid YouTube Music (`InnerTube` + `NewPipeExtractor` + `poToken`)
- **Browse & Search (`InnerTube WEB_REMIX` via Ktor 3.6.2):** Home Quick Picks, Moods/Genres, Search (Songs, Videos, Albums, Artists, Playlists), Up-Next Radio continuations, Artist & Album detail screens.
- **Resilient Stream Resolver (multi-client fallback):**
  1. Attempt direct player resolution via InnerTube (`ANDROID_VR` / `TVHTML5_SIMPLY_EMBEDDED_PLAYER` / `WEB_REMIX`),
  2. Apply `NewPipeExtractor v0.27.0` cipher & throttling `n`-parameter deciphering,
  3. On-device hidden `WebView` `poToken` / `visitorData` provider when YouTube challenges requests with BotGuard checks.
- **ProGuard / R8:** Include Rhino JS engine keep rules (`org.mozilla.javascript.**`) required by `NewPipeExtractor`.
- **Done when:** Searching any track streams audio reliably via `ResolvingDataSource` with album art, radio queue, and artist/album navigation.

### Chunk 6: Account Integrations (YTM Cookie Sync + 100% Free Spotify Import)
- **YouTube Music Account Sync:**
  - In-app `WebView` sign-in to `music.youtube.com` capturing session cookies (`SAPISID`, `__Secure-3PAPISID`, `SID`) stored encrypted locally.
  - Computes `SAPISIDHASH` authorization header on `WEB_REMIX` browse requests to load user's Liked Music, Saved Playlists, and Library.
- **Spotify Playlist & Library Integration (100% Free — Zero Premium / Dev Key Required):**
  - *Why:* Spotify's 2025/2026 Developer Dashboard requires an active Spotify Premium subscription to create a Client ID and caps Development Mode apps at 5 users.
  - **Primary $0 Path (No Login/Key Needed):** Public Spotify Playlist/Album/Track URL importer (parses Spotify Web/Embed metadata JSON for unlimited tracks) **plus** Spotify CSV/JSON import (e.g. Exportify backups for Liked Songs).
  - **Optional Power-User Path:** Bring-Your-Own Spotify Client ID PKCE (`http://127.0.0.1:<port>/callback`) or WebView session import for personal library sync.
- **Fuzzy Track Matcher:** Matches `title + primary artist + duration (±5s)` against YTM (preferring official audio / Topic uploads over lyric/music videos) with an interactive match-review & progress UI.
- **Done when:** User can sign into YTM or paste any public Spotify playlist URL / CSV and immediately play the matched playlist inside FreeWave.

### Chunk 7: Spotify WebView Auth (`sp_dc`) & Token Handshake *(~20–25 min, No USB Needed)*
- **`SpotifyLoginWebViewDialog`:** Dedicated embedded Chrome-UA WebView (`accounts.spotify.com`) capturing the `sp_dc` session cookie + manual `sp_dc` paste fallback stored encrypted in Android Keystore (`SecureTokenVault`).
- **`SpotifyAuthRepository`:** Fetches dynamic Web Player TOTP + server-time sync and exchanges `sp_dc` for personal Web Player & `client_token` (`open.spotify.com/api/token` + `clienttoken.spotify.com`) with `$0` cost and zero Spotify Developer Client ID.
- **Done when:** WebView captures `sp_dc` cleanly and JVM unit tests verify encrypted cookie persistence, TOTP generation, and token exchange.

### Chunk 8: Direct Spotify Catalog Engine & Non-Destructive Room Migration *(~25–30 min, No USB Needed)*
- **`SpotifyWebApiClient` & `SpotifyLibraryRepository`:** Directly fetches authenticated **Liked Songs**, **Personal & Saved Playlists**, **Followed Artists**, **Saved Albums**, **Spotify Search**, and **Home/Radio Mixes** via full paginated API/Pathfinder calls (zero truncated/broken lists).
- **Room Schema v2 (`Migration(1, 2)`):** Non-destructive migration storing Spotify track IDs, liked flags, and catalog entities without losing existing playlists, EQ presets, or settings.
- **Done when:** Authenticated Spotify library entities load completely and Room migration + parser JVM unit tests pass.

### Chunk 9: Default Source Switcher (`YTM | Spotify`) & Silent Cached Audio Mapping *(~20–25 min, No USB Needed)*
- **Global `DefaultMusicSource` (`YTM | SPOTIFY`):** Cold-start opens directly into `YouTube Music` with zero login gate; Settings & quick Header pill allow toggling anytime (connecting Spotify auto-activates Spotify mode and cleanly falls back to YTM if disconnected).
- **Zero Blocking Match Wizard:** Tapping any Spotify Liked Song, Playlist track, Artist track, or Search result plays immediately by resolving full-length audio silently in the background, caching the Spotify-to-stream mapping persistently in Room, and exposing an optional *"Fix audio source"* action only in track overflow / Now Playing (retiring manual URL/CSV matching to an optional utility).
- **Done when:** Header/Settings source switching works seamlessly and Spotify tracks map/cache silently with JVM tests passing.

### Chunk 10: `<= 2s` Playback Latency, Queue Pre-Warming & `UNPLAYABLE` Auto-Healing *(~20–25 min, No USB Needed)*
- **ExoPlayer Fast-Start & Parallel Racing:** Tune `DefaultLoadControl` (`bufferForPlaybackMs` `1,500ms` -> `~300ms`, rebuffer `~750ms`), parallelize `HybridYtmStreamProvider` client racing (`VISIONOS`/`IOS`/`ANDROID`/`NewPipe`) & concurrent `OkHttpStreamUrlProber` (`0-1023` + `1 MiB` probes), and add hot HTTP 403 failover inside `ChunkedRangeDataSource`.
- **Queue Pre-Warming & Auto-Healing:** Pre-resolve next queue tracks in `PlaybackController` across Wi-Fi & 5G (with optional Data Saver Wi-Fi-only toggle), and auto-fallback to duration-matched clean audio / Music-Video audio whenever an unauthenticated official YTM Art Track returns `UNPLAYABLE`, fixing streaming/seek/network edge cases.
- **Done when:** Parallel race, pre-warm, and `UNPLAYABLE` fallback unit tests pass and local compile succeeds.

### Chunk 11: Live Circular Download Rings, MB/Speed Counters & Notification Bar *(~20–25 min, No USB Needed)*
- **Live Transfer Telemetry:** Extend `OfflineDownloadEntry` with EMA-smoothed `speedBytesPerSec` and `bytesDownloaded / contentLength` (`"X.X / Y.Y MB • Z.Z MB/s"`).
- **In-App Circular Progress & Rich Notification:** Swap static track-row download buttons for animated **circular progress rings** across Home/Search/Playlists/Downloads, add a **Floating Draggable Circular Download Pill**, and upgrade `FreeWaveDownloadService` notifications with live MB, speed, waiting state, and `Cancel` / `Retry` actions.
- **Done when:** Circular progress widgets, speed calculation tests, and rich notification builder compile and pass unit tests.

### Chunk 12: Clean Liquid Glass Home Studio, Permissions Onboarding, Battery Guard & App Icon *(~25–30 min, No USB Needed)*
- **Liquid Glass Home Studio:** Uncluttered AMOLED + `Haze 2.2.0` Home screen with minimal glass Top Bar (greeting, `YTM / Spotify` quick-switch pill, Update badge, zero tech subtitles), compact 2-column `Jump Back In / Recently Played` tiles, crisp `Quick Picks` cards with circular download badges, glass Mood pills, and clean Album/Mix carousels.
- **Onboarding Permissions & Background Guard:** First-launch Liquid Glass `Setup Permissions` sheet + Settings card prompting `POST_NOTIFICATIONS`, `READ_MEDIA_AUDIO`, 1-tap `REQUEST_INSTALL_PACKAGES`, OEM `PowerManager` Battery Unrestricted launcher (Xiaomi/Samsung/OnePlus/Vivo), and Bluetooth AVRCP / pause-on-disconnect polish.
- **Official App Icon (`docs/brand/freewave_app_icon.jpg`):** Generate Android adaptive launcher mipmaps (`ic_launcher`, `ic_launcher_round`, `mipmap-anydpi-v26` on `#000000`) and wire into `AndroidManifest.xml`.
- **Done when:** Clean APK builds with custom launcher icon, onboarding permissions sheet, and Liquid Glass Home UI.

### Chunk 13: Resumable Zero-Data-Loss In-App Auto-Updater & Release Signing *(~25–30 min, No USB Needed)*
- **GitHub Releases Auto-Updater:** Build `AppUpdateManager` (throttled launch check + daily WorkManager check + Settings trigger), Liquid Glass in-app Update Dialog/Banner & system notification, OkHttp HTTP `Range` resumable APK download synced with `NetworkResilienceMonitor` (`Wi-Fi <-> 5G+`, live `MB • Speed` & circular progress), SHA-256 verification, and `PackageInstaller` (`UpdateInstallReceiver`, scoped `FileProvider`).
- **Signing & Upgrade Safety:** Configure consistent Release Keystore via GitHub Actions Secrets (`.github/workflows/release.yml`), strict non-destructive Room migration verification tests, and Settings JSON Backup/Restore safeguard so all user playlists, accounts, EQ presets, and settings persist across upgrades.
- **Done when:** Updater resume, SHA-256 check, and migration safeguard unit tests pass.

### Chunk 14: App & GitHub Security Hardening + Live USB Verification #1 *(~20–25 min Coding + ~25–35 min Live USB Check)*
- **Security Hardening:** Manifest `android:allowBackup="false"`, strict HTTPS `network_security_config.xml`, locked-down Auth/poToken WebViews (no file/content/mixed-content access, HTTPS host allowlist, sign-out cookie wipe), `SafeLogger` token/signed-URL redaction, Node-24 least-privilege `android-ci.yml` + `lintDebug`, `.github/dependabot.yml`, secret scanning (Gitleaks/CodeQL), and `SECURITY.md`.
- **Live USB Check #1 on Phone (`Chunks 7–14`):** Plug in USB debugging once to verify real Spotify WebView login (`sp_dc`), direct Liked Songs/Playlists/Artists/Home/Search, `< 2s` track start + `UNPLAYABLE` fallback, circular/MB/speed download notifications, Clean Liquid Glass Home, Permissions/Battery prompts, custom launcher icon, and resumable updater across `Wi-Fi <-> 5G+`.

### Chunk 15: Synced Offline Lyrics (`LRCLIB` + Room `.lrc` Cache) *(~20–25 min, No USB Needed)*
- **Synced Lyrics Engine:** Fetch time-synced `.lrc` lyrics (plus plain fallback) from `LRCLIB`, persist `.lrc` lyrics in Room (`Migration(2, 3)`) so synced lyrics continue working in `Offline Only Mode`, and render smooth auto-scrolling highlighted lines with tap-to-seek.
- **Done when:** `.lrc` parser, Room offline lyrics migration, and UI compile & pass unit tests.

### Chunk 16: AGSL Liquid Glass Now Playing, Spotify Canvas & Music Video Toggle *(~25–30 min, No USB Needed)*
- **Now Playing Immersion:** `Palette` dynamic album-art color mesh, API 33+ `AGSL RuntimeShader` refraction lens card around expanding artwork, optional **Spotify Canvas** looping motion backgrounds (with Settings AMOLED battery toggle), and seamless Audio <-> Music Video `PlayerSurface` swap preserving exact `currentPosition`.
- **Done when:** Canvas resolver, AGSL fallback/shader state, and PlayerSurface audio/video swap compile cleanly.

### Chunk 17: Pre-Release APK Security Gate + Live USB Verification #2 *(~25–30 min incl. USB Check)*
- **Automated Security & Compatibility Gate:** Release Keystore APK Signature Scheme `v2 + v3` (never `CN=Android Debug`), automated `apksigner verify --verbose`, `zipalign` + `16 KB` ELF page-alignment verification (Android 15/16), strict Android Lint security checks failing CI on errors, non-debuggable R8 `assembleRelease` (`proguard-rules.pro` verified), universal ABI packaging, and minimal Manifest/permission audit.
- **Live USB Check #2 on Phone (`Chunks 15–17`):** Verify AGSL Now Playing, offline lyrics, Spotify Canvas, Audio/Video swap, and clean in-place Release APK installation with zero Play Protect/MIUI warnings.

### Chunk 18: Local Hi-Res `MediaStore` Scanner, Storage Manager & `.freewave-backup` *(~25–30 min, No USB Needed)*
- **Local Scanner & Storage Manager:** Auto-index device FLAC/MP3/AAC/OGG/WAV files (embedded art/tags & multichannel Spatializer metadata), add `stream_cache` vs `offline_downloads` storage analytics, Clear Cache, and `Downloaded Only` filter toggle.
- **Portable Backup:** Implement manual `.freewave-backup` Export/Import in Settings preserving Playlists, EQ presets, AutoEQ profiles, and Preferences across devices.
- **Done when:** MediaStore scanner queries, backup serialization, and unit tests pass cleanly.

### Chunk 19: Glassmorphic Home Widget, Android Auto & Final Release Check + Live USB Verification #3 *(~25–30 min incl. USB Check)*
- **Widget & Auto:** Frosted-glass Android Home-Screen music widget (`Glance` / RemoteViews) with artwork + Play/Pause/Next controls, structured Android Auto `MediaBrowserService` browse tree inside `FreeWavePlaybackService`, and final automated GitHub Release workflow check.
- **Live USB Check #3 on Phone (`Chunks 18–19`):** Verify local Hi-Res scanning on device storage, MIUI Home-Screen widget rendering, `.freewave-backup` export/import, and final signed Release APK sign-off.
