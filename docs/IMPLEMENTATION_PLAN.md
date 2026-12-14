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

## Chunked Build Plan (8 Independent Chunks)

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

### Chunk 7: Rich Media — Synced Lyrics, Music Video Toggle & AGSL Liquid Glass Now Playing
- **Synced Lyrics (`LRCLIB` API):** Fetches time-synced `.lrc` lyrics (fallback to plain lyrics) with smooth auto-scroll, active-line glow, and tap-to-seek.
- **Liquid Glass Now Playing Screen & Dynamic-Island HUD:**
  - `Palette` color extraction from album art driving animated mesh/gradient backdrops and notification accent theming.
  - **Haze 2.2.0** (`hazeGlass`) + **AGSL `RuntimeShader` (API 33+)** interactive refraction lens card around full-screen expanding album artwork, Dynamic-Island-inspired compact playback pill/motion controls, and frequency-reactive animated waveform scrubber synced with lyrics/chapters.
- **Audio <-> Music Video Toggle:** Resolves matching video stream via InnerTube/NewPipe and seamlessly swaps playback at exact `currentPosition` inside a Compose `PlayerSurface` (`media3-ui-compose`).
- **Done when:** Full-screen player renders dynamic colors, real-time synced lyrics, and switches cleanly between Audio-only and Music Video modes.

### Chunk 8: Local File Scanner, Offline Manager & Release Build
- **Local Audio Scanner (`MediaStore.Audio.Media`):** Indexes device FLAC/MP3/AAC/OGG/WAV files (reading embedded art/tags & multichannel metadata for hardware Spatializer) and merges them cleanly with YTM/Spotify playlists.
- **Offline Downloads UI:** Active download queue, per-playlist/track download buttons, cache vs. download storage meter, Clear Stream Cache, and `Downloaded Only` filter toggle.
- **Release Polish:** R8 shrinking verification, `proguard-rules.pro` validation, GitHub Release APK signing workflow.
