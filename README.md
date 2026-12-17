<div align="center">

# FreeWave

**A 100% free, zero-backend, audiophile-grade Android music player built with Kotlin, Jetpack Compose, Liquid Glass UI, Media3, and on-device DSP.**

[![Android CI](https://github.com/purshottamrakesh/FreeWave/actions/workflows/android-ci.yml/badge.svg)](https://github.com/purshottamrakesh/FreeWave/actions/workflows/android-ci.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
![Min SDK](https://img.shields.io/badge/Min%20SDK-28%20(Android%209)-3DDC84?logo=android&logoColor=white)
![Target SDK](https://img.shields.io/badge/Target%20SDK-36%20(Android%2016)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203%20%2B%20Haze%202.2-4285F4?logo=jetpackcompose&logoColor=white)

[Features](#-highlights--planned-architecture) • [Build Roadmap](#-8-chunk-build-roadmap) • [Tech Stack](#-tech-stack) • [Getting Started](#-getting-started) • [Contributing](CONTRIBUTING.md)

</div>

---

## Why FreeWave?

**FreeWave** is a clean-room, open-source Android music client inspired by [LastWave-Native](https://github.com/Clash-Projects/LastWave-Native). Every feature—audio extraction, playlist matching, synchronized lyrics, offline caching, and real-time frequency/spatial DSP—runs **100% on-device** with **$0 server infrastructure** and **zero ad or analytics SDKs**.

---

## ✨ Highlights & Planned Architecture

> **Development Status:** FreeWave is actively being built in **19 modular, verified chunks** (`<= 30 min` each). **Chunks 1–13** are complete and verified (`85/85` JVM unit tests passing across 21 suites; Chunks 1–6 live-verified on physical Android 16 hardware). **Chunks 14–19** remain, starting with App & GitHub Security Hardening + Live USB Verification #1.

| Domain | Architecture & Capabilities | Status |
| :--- | :--- | :---: |
| **Liquid Glass UI** | AMOLED Dark & Dynamic Material You theming backed by **Haze `2.2.0`** real-time refraction/blur (`hazeGlass` / `hazeBlur`), Clean Liquid Glass Home Studio (greeting header, compact `YTM \| Spotify` pill, 2-column `Jump Back In` grid, glass mood pills), adaptive brand icon, `SetupPermissionsSheet` + OEM Battery Guard, floating `MiniPlayerBar` & animated waveform scrubber | ✅ Done *(Chunks 1, 3 & 12)* |
| **Local Persistence** | **Room `2.8.5`** (`tracks`, `playlists`, ordered `playlist_track_cross_ref`, `eq_presets`, `search_history`, `play_history`) + **DataStore** settings & 6 built-in EQ/spatial profiles | ✅ Done *(Chunk 2)* |
| **Media3 Playback & Caching** | `FreeWavePlaybackService` (`MediaSessionService` + `FreeWaveBitmapLoader` + `FreeWaveMediaNotificationProvider`), `FreeWaveDownloadService`, lazy `ResolvingDataSource` for `ytm://` URIs, isolated LRU stream cache vs. `NoOpCacheEvictor` offline downloads, `PlaybackController`, `SleepTimerController` (presets + Custom duration dialog) & Library local audio picker | ✅ Done *(Chunk 3)* |
| **On-Device Audio DSP** | Custom **Mid-Side Stereo Widener + Binaural Crossfeed + 12-Band PCM Spectrum** `SpatialAudioProcessor`, **15-band EQ** (`25 Hz – 16 kHz`) + 3-band MBC + Limiter via `DynamicsProcessing`, `AutoEqParser`, Skip Silence, Crossfade, ReplayGain/LUFS, `SpatializerHelper` & interactive `AudioDspSheet` | ✅ Done *(Chunk 4)* |
| **Hybrid YouTube Music** | Ktor `InnerTubeClient` + `NewPipeExtractor v0.27.0`, concurrent `OkHttpStreamUrlProber` (`1 MiB` cliff probe in 1 RTT), hedged parallel client racing, `300ms` fast-start `DefaultLoadControl`, hot HTTP 403 `ChunkedRangeDataSource` failover, `QueuePreWarmer` (Wi-Fi + 5G / Data Saver toggle) & `UnplayableTrackHealer` | ✅ Done *(Chunks 5 & 10)* |
| **Account & Playlist Sync** | Keystore-encrypted YTM cookie sync (`SAPISIDHASH`, `YtmLoginWebViewDialog`), **$0 Spotify Web Auth & Direct Catalog** (Liked Songs, Playlists, Followed Artists, Saved Albums & Search) & **Default Source Switcher (`YTM | Spotify`)** with silent cached `spotify://` audio mapping | ✅ Done *(Chunks 6–9)* |
| **Offline Downloads & Network Resilience** | Always-highest-bitrate offline downloads (`DownloadManager`, 4 workers), live EMA speed/MB circular progress rings, draggable `FloatingDownloadPill`, rich `Cancel`/`Retry` notifications, lossless `.ogg` `MediaStore` export to `Music/FreeWave`, `ResumableApkDownloader` (`Range` resume + SHA-256 + `PackageInstaller`) & `SettingsBackupManager` JSON backup | ✅ Done *(Chunks 6, 11 & 13)* |
| **Rich Media Now Playing** | Offline-cached synced `.lrc` lyrics (`LRCLIB`), dynamic `Palette` gradients, AGSL `RuntimeShader` refraction, optional Spotify Canvas motion, seamless Audio ↔ Music Video switching & Pre-Release Security Gate | ⏳ Planned *(Chunks 15–17)* |
| **Local Library & Release** | `MediaStore` local FLAC/MP3/AAC/OGG auto-scanner, Glassmorphic Home Widget, Android Auto browse tree, `.freewave-backup` Export/Import & Release automation | ⏳ Planned *(Chunks 18–19)* |

---

## 🗺️ 19-Chunk Build Roadmap

Detailed technical specifications for every phase live in [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md).

- [x] **Chunk 1:** Project Scaffold, AGP 9.1.1 / SDK 37 Setup, Permissions & Liquid Glass Shell
- [x] **Chunk 2:** Room `2.8.5` Database, DAOs, Repositories, Built-in EQ Presets, DataStore & Robolectric Tests
- [x] **Chunk 3:** Media3 Playback Engine, Isolated Stream/Download Caches, Rich Artwork Notification, Animated Waveform Playing UI & Custom Sleep Timer *(17/17 JVM unit tests + live phone verification passing on Android 16)*
- [x] **Chunk 4:** Audio DSP Engine (Mid-Side Spatializer, `DynamicsProcessing` 15-Band EQ, AutoEQ, Crossfade & Live Spectrum UI) *(25/25 JVM unit tests + live phone verification passing on Android 16)*
- [x] **Chunk 5:** Hybrid YouTube Music (`InnerTube` + `NewPipeExtractor v0.27.0` + `OkHttpStreamUrlProber` + `ChunkedRangeDataSource` + `poToken`) *(53/53 JVM unit tests + live Android 16 verification passing)*
- [x] **Chunk 6:** Account Integrations, Max-Quality Offline Downloads (`Music/FreeWave/` `.ogg` export) & Network-Switch Resilience *(53/53 JVM unit tests + live Android 16 verification passing)*
- [x] **Chunk 7:** Spotify WebView Auth (`sp_dc` Cookie in Keystore) & Dynamic Web Player TOTP Token Handshake *(57/57 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 8:** Direct Spotify Catalog Engine (Liked Songs, Playlists, Artists, Albums, Home, Search) & Non-Destructive Room v2 Migration *(59/59 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 9:** Default Source Switcher (`YTM | Spotify`) & Silent Cached Audio Mapping *(64/64 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 10:** `<= 2s` Playback Latency, Pre-Warming & `UNPLAYABLE` Auto-Healing *(71/71 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 11:** Live Circular Download Rings, MB/Speed Counters, Floating Pill & Rich Notification Bar *(75/75 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 12:** Clean Liquid Glass Home Studio, Permissions Onboarding, Battery/AVRCP Guard & Adaptive App Icon *(80/80 JVM unit tests + `assembleDebug` passing)*
- [x] **Chunk 13:** Resumable Zero-Data-Loss In-App Auto-Updater & Consistent Release Signing *(85/85 JVM unit tests + `assembleDebug` passing)*
- [ ] **Chunk 14:** App & GitHub Security Hardening + Live USB Verification #1 *(~20–25 min + ~25–35 min USB check)*
- [ ] **Chunk 15:** Synced Offline Lyrics (`LRCLIB` + Room `.lrc` Cache & Auto-Scroll) *(~20–25 min)*
- [ ] **Chunk 16:** AGSL Liquid Glass Now Playing, Optional Spotify Canvas & Music Video Toggle *(~25–30 min)*
- [ ] **Chunk 17:** Pre-Release APK Security Gate (`v2+v3`, `16 KB`, `apksigner`, `Lint`, R8) + Live USB Verification #2 *(~25–30 min incl. USB check)*
- [ ] **Chunk 18:** Local Hi-Res `MediaStore` Scanner, Storage Manager & Portable `.freewave-backup` *(~25–30 min)*
- [ ] **Chunk 19:** Glassmorphic Home Widget, Android Auto Browse Tree & Final Release Check #3 *(~25–30 min incl. USB check)*

---

## 🛠️ Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Build & Toolchain** | Gradle `9.3.1`, AGP `9.1.1`, Built-in Kotlin `2.3.20`, KSP `2.3.6`, JDK `17` (`desugar_jdk_libs 2.1.4`) |
| **UI & Visual Effects** | Jetpack Compose (BOM `2026.04.01`), Material 3, Navigation Compose `2.8.8`, **Haze `2.2.0`**, Palette KTX, Coil 3 |
| **DI & Storage** | Dagger Hilt `2.61`, Room `2.8.5`, Preferences DataStore `1.1.1`, Kotlinx Serialization `1.7.3` |
| **Audio & Networking** | AndroidX Media3 `1.11.1` (`ExoPlayer`, `MediaSession`, `ui-compose`, `datasource-okhttp`), Ktor `3.6.2` (`OkHttp`), `NewPipeExtractor v0.27.0` |
| **Testing** | JUnit 4, Kotlinx Coroutines Test, Robolectric `4.18.1`, AndroidX Test Core, Room Testing |

---

## 📂 Project Structure

```text
FreeWave/
├── .github/                  # CI workflow, bug/feature forms, PR template
├── docs/
│   └── IMPLEMENTATION_PLAN.md
├── gradle/
│   ├── libs.versions.toml    # Centralized Gradle version catalog
│   └── wrapper/
└── app/
    ├── schemas/              # Exported Room database schemas (versioned)
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   └── java/com/freewave/app/
        │       ├── FreeWaveApp.kt
        │       ├── MainActivity.kt
        │       ├── data/
        │       │   ├── local/        # Entities, DAOs, RoomConverters, BuiltInEqPresets, FreeWaveDatabase
        │       │   ├── preferences/  # DataStore UserPreferences, PreferencesRepository & SecureTokenVault (AES-GCM)
        │       │   ├── remote/
        │       │   │   ├── spotify/  # SpotifyParsers, SpotifyToYtmMatcher & SpotifyImportService ($0 URL/CSV/JSON)
        │       │   │   └── ytm/      # InnerTubeClient, SapisidHashUtil, InnerTubeParsers & YtmRepository
        │       │   └── repository/   # LibraryRepository & EqRepository
        │       ├── di/               # Hilt DatabaseModule, NetworkModule & PlaybackModule
        │       ├── playback/         # CacheHolder, OfflineDownloadRepository, NetworkResilienceMonitor, FreeWaveLoadErrorHandlingPolicy, Services
        │       └── ui/
        │           ├── accounts/     # AccountSyncViewModel, LibraryHubScreen, SpotifyImportSheet & YtmLoginWebViewDialog
        │           ├── navigation/   # FreeWaveShell, Liquid Glass MiniPlayerBar, Player Sheet & Settings
        │           ├── playback/     # PlaybackViewModel & NowPlayingMotionUi
        │           ├── theme/        # AMOLED theme & Modifier.liquidGlass()
        │           └── ytm/          # YtmBrowseViewModel, YtmHomeScreen, YtmSearchScreen, YtmBrowseDetailScreen
        └── test/java/com/freewave/app/
            ├── data/                 # Room, DataStore, InnerTubeParsers, SapisidHashUtil, SpotifyParsers & Matcher tests
            └── playback/             # SleepTimer, StreamUriResolver, OfflineDownloadAndResilience, HybridYtmStreamProvider & DSP tests
```

---

## 🚀 Getting Started

### Prerequisites
* **JDK 17** (Eclipse Temurin 17 recommended)
* **Android SDK** with:
  * `platforms;android-37` (`compileSdk = 37`)
  * `build-tools;37.0.0` (and `36.0.0`)
  * `platform-tools`
* Android Studio (or CLI with `ANDROID_HOME` / `local.properties` configured)

### Build & Run Tests Locally

1. **Clone the repository**
   ```bash
   git clone https://github.com/purshottamrakesh/FreeWave.git
   cd FreeWave
   ```

2. **Point Gradle to your Android SDK** (if `ANDROID_HOME` is not already set, create `local.properties` in the repo root):
   ```properties
   sdk.dir=/path/to/Android/Sdk
   ```

3. **Run the JVM unit tests** (Room SQLite via Robolectric + DataStore tests):
   ```bash
   ./gradlew testDebugUnitTest
   ```
   *(On Windows PowerShell: `.\gradlew.bat testDebugUnitTest`)*

4. **Build the Debug APK**:
   ```bash
   ./gradlew assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

---

## 🤝 Contributing

Contributions, bug reports, and audio DSP ideas are welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

## 📄 License & Disclaimer

* **License:** Distributed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for the full text.
* **Disclaimer:** FreeWave is an independent client application for personal playback and local audio customization. Users are responsible for complying with the terms of service of any external services they connect to.

---

<div align="center">
Made with Jetpack Compose, Media3, and a love for clean audio.
</div>
