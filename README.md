<div align="center">

# UNI-Down

**All-in-One Private Media Downloader, Encrypted Vault, Player & Studio for Android**

[![English](https://img.shields.io/badge/Lang-English-0F766E?style=flat-square)](README.md)
[![العربية](https://img.shields.io/badge/%D8%A7%D9%84%D9%84%D8%BA%D8%A9-%D8%A7%D9%84%D8%B9%D8%B1%D8%A8%D9%8A%D8%A9-1E293B?style=flat-square)](README.ar.md)
[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-1E293B?style=flat-square)](README.es.md)
[![Français](https://img.shields.io/badge/Langue-Fran%C3%A7ais-1E293B?style=flat-square)](README.fr.md)
[![Deutsch](https://img.shields.io/badge/Sprache-Deutsch-1E293B?style=flat-square)](README.de.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)](#build--setup)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tech-stack)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#tech-stack)
[![Encryption](https://img.shields.io/badge/Vault-AES--256--GCM-0F766E?style=flat-square)](#privacy--security)
[![License](https://img.shields.io/badge/License-GPL--3.0-1E293B?style=flat-square)](LICENSE)

[Get App](#-get-uni-down) · [Showcase](#-app-showcase) · [Features](#-core-features) · [Privacy & Security](#-privacy--security) · [Architecture](#-project-structure) · [Build & Setup](#-build--setup)

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 📥 Get UNI-Down

| Method | Best For | How to Get It |
| :--- | :--- | :--- |
| **GitHub Releases (APK)** | Direct sideload on Android 8.0+ | Download the `universal` APK (or `arm64-v8a` / `armeabi-v7a` split) from the **Releases** tab and install it on your device. |
| **F-Droid** | Automatic FOSS updates | Pre-configured with `fastlane/` metadata, `GPL-3.0` license, and reproducible builds (`dependenciesInfo` disabled) for F-Droid publishing. |
| **Build from Source** | Developers & verification | Clone the repository and run `./gradlew assembleRelease` (see [Build & Setup](#-build--setup)). |

> **Tip:** Enable **Install unknown apps** for your browser or file manager if sideloading the APK directly. Verify your device architecture (`arm64-v8a` for modern phones, or pick `universal` if unsure).

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🎬 App Showcase

| Search & Multi-Quality Extraction | Downloads & Queue Filters |
| :---: | :---: |
| <img src="docs/media/01-search-extract.gif" width="260" alt="Search and Extraction" /><br><sub>Paste any link or tap a recent link · Extracts MP4, HD + Audio Merge & M4A</sub> | <img src="docs/media/02-downloads-ffmpeg.gif" width="260" alt="Downloads and Queue Filters" /><br><sub>Live download progress · Filter by All, Active, Completed & Failed</sub> |

| My Files & Vault Selection | Media3 Player & Settings |
| :---: | :---: |
| <img src="docs/media/03-vault-files.gif" width="260" alt="My Files and Vault" /><br><sub>Smart category tabs · Multi-select actions for Vault lock, move & delete</sub> | <img src="docs/media/04-player-editors.gif" width="260" alt="Media3 Player and Settings" /><br><sub>Built-in Media3 video player with controls, share, lock & privacy settings</sub> |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## ✨ Core Features

### 🔍 Search & Extraction Engine
- **Multi-Platform Support:** Extract video, audio, chapters, and subtitles via embedded **yt-dlp** (`youtubedl-android`), direct media URLs, **HLS (`.m3u8`)**, **DASH (`.mpd`)**, and an optional custom extractor API.
- **Floating Share-Sheet & Quick Tile:** Share any link to the translucent **Configure & Download** overlay (with 1-tap **320 kbps tagged MP3 + cover art**, **Clip Range**, and **Save to Vault**), or launch from the **Quick Settings Tile**.
- **Built-in Stream-Sniffer Browser:** Ad-blocking WebView sniffer (`SiteCookieLoginActivity`) that captures live `.m3u8`, `.mpd`, `.mp4`, `.mp3`, and `.m4a` streams on authenticated or dynamic sites.
- **Dedicated Instagram Engine:** Download Posts, Reels, Carousels, Highlights, Stories, and browse profiles (`InstagramProfileSheet`).
- **Privacy URL Sanitizer:** Automatically strips tracking parameters (`?si=`, `?igsh=`, `utm_*`, `fbclid`) on paste and share.

### ⚡ High-Speed Download Manager
- **Parallel Chunking & Speed Control:** `ChunkedDownloader` and `HlsParallelDownloader` split streams for fast, resumable transfers with configurable **Bandwidth Speed Limit** and **Filename Templates**.
- **Foreground Service, Schedule & Queue:** Reliable background execution via `DownloadTaskRunner`, **Pause All / Resume All**, **Overnight Wi-Fi Schedule**, **SponsorBlock** segment skipping, and weekly opt-in `yt-dlp` updates.
- **Auto-Muxing & Chapter Splitting:** Embedded **FFmpegKit** merges separate HD video/audio streams, embeds ID3/MP4 tags + cover art, and optionally splits chapters into individual tracks.

### 📁 File Manager & Encrypted Vault
- **Smart Categories:** Organize by `Folders`, `Videos`, `Audio`, `Images`, `Documents`, `Archives`, and `Trash` (with restore & empty trash).
- **Power Utilities:** Create folders, rename, move, copy, **ZIP compress/extract**, **find duplicates**, and **record audio**.
- **Private Vault:** Streaming **AES-256-GCM** file encryption (`VaultCryptoHelper`) protected by **Biometric** authentication and a custom **PIN** (`VaultAuthHelper`).

### 🎞️ Built-in Player, Viewers & Studio Editors
- **Media3 Player:** Supports MP4, HLS, DASH, **Picture-in-Picture (PiP)**, configurable skip intervals, and swipe gestures for brightness & mute.
- **Document & Text Viewers:** Built-in **PDF**, **Office/Doc**, **GIF**, and **Text/Markdown** (CommonMark) viewers.
- **Offline Editors:** Trim videos or convert clips to GIF with **FFmpegMuxer**, and apply filters/adjustments in **ImageEditorActivity**.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🛡️ Privacy & Security

| Protection Layer | Implementation |
| :--- | :--- |
| **Vault Blob Encryption** | Streaming `AES-256-GCM` backed by Android Keystore (`VaultCryptoHelper`) |
| **Session & Cookie Isolation** | Keystore-encrypted `InstagramSessionStore` & `SiteCookieStore` (`AES-256-GCM`) |
| **Metadata Stripping** | Automatic **EXIF & GPS** removal from downloaded JPEGs |
| **Gallery Isolation** | `.nomedia` support to keep private downloads out of the device Gallery |
| **Screen Privacy** | `FLAG_SECURE` toggle to block screenshots and hide app previews in Recents |
| **One-Tap Privacy Wipe** | Instantly clears cookies, active sessions, and temporary caches from Settings |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🎨 Customization

- **Themes:** Dark, Light, and System Default built with **Material 3**.
- **Bilingual UI:** Full **English** and **Arabic (`العربية`)** support with automatic RTL layout switching.
- **Launcher Icons:** 8 selectable app icon styles (`LauncherIconHelper`).
- **Storage Modes:** Save to `My Files`, `By Source`, `By File Type`, `Ask Me Every Time`, or any **Public / SD-Card Folder (SAF)** without duplicate copies.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 📂 Project Structure

```text
UNI-Down/
├── app/src/main/java/com/unidown/app/
│   ├── data/
│   │   ├── db/          # Room database, DownloadDao, DownloadEntity
│   │   ├── model/       # Domain models
│   │   └── prefs/       # AppPreferences (themes, privacy, paths, extractor)
│   ├── engine/
│   │   ├── downloader/  # ChunkedDownloader, HlsParallelDownloader, DownloadService
│   │   ├── extractor/   # MediaExtractorEngine, YtDlpManager
│   │   ├── ffmpeg/      # FFmpegMuxer (merge, trim, GIF)
│   │   ├── files/       # FileManagerRepository, PublicMediaExporter
│   │   ├── instagram/   # InstagramExtractor, InstagramSessionStore
│   │   └── security/    # VaultCryptoHelper, VaultAuthHelper, SiteCookieStore, SecurityPrivacyHelper
│   └── ui/
│       ├── downloads/   # Queue & progress UI
│       ├── editors/     # VideoEditorActivity, ImageEditorActivity
│       ├── folders/     # File manager, Vault UI, MediaPreviewOverlay
│       ├── instagram/   # Login, ProfileSheet, QuickDownloadActivity
│       ├── player/      # Media3 MediaPlayerActivity & PlaybackService
│       ├── search/      # Link input, extraction & format sheet
│       ├── settings/    # Preferences, Privacy Wipe, LauncherIconHelper
│       ├── theme/       # Material 3 colors, typography & theme
│       └── viewers/     # PDF, Doc, GIF & Text/Markdown viewers
├── fastlane/            # F-Droid store metadata & changelogs
├── gradle/libs.versions.toml
└── docs/media/          # Showcase GIFs & animated SVG dividers
```

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🧰 Tech Stack

| Layer | Libraries |
| :--- | :--- |
| **UI & Navigation** | Jetpack Compose (BOM `2026.06.00`), Material 3, Navigation Compose, Coil + Coil GIF |
| **Media & Processing** | AndroidX Media3 (`1.11.1` ExoPlayer / HLS / DASH / Session), FFmpegKit Full (`8.1.9`) |
| **Extraction & Network** | `youtubedl-android` (`0.18.1`), OkHttp (`4.12.0`), Retrofit (`2.11.0`), Gson (`2.12.1`) |
| **Storage & Background** | Room (`2.8.5` + KSP), WorkManager (`2.10.0`), Kotlin Coroutines (`1.10.1`) |
| **Security** | Android Keystore (`AES-256-GCM`), AndroidX Biometric (`1.1.0`) |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🚀 Build & Setup

### Prerequisites
- **Android Studio** (or Android SDK CLI) with **SDK 36** and **JDK 17+**
- `ANDROID_HOME` set (or let Gradle/Android Studio generate `local.properties`)

### Build Commands

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build release APK (universal + arm64-v8a / armeabi-v7a splits)
./gradlew assembleRelease
```

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div align="center">

**UNI-Down** · Fast, private, and built for offline-first media control.

</div>
