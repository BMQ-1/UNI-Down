<div align="center">

# UNI-Down

**Privater All-in-One-Medien-Downloader, verschlüsselter Tresor, Player & Studio für Android**

[![English](https://img.shields.io/badge/Lang-English-1E293B?style=flat-square)](README.md)
[![العربية](https://img.shields.io/badge/%D8%A7%D9%84%D9%84%D8%BA%D8%A9-%D8%A7%D9%84%D8%B9%D8%B1%D8%A8%D9%8A%D8%A9-1E293B?style=flat-square)](README.ar.md)
[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-1E293B?style=flat-square)](README.es.md)
[![Français](https://img.shields.io/badge/Langue-Fran%C3%A7ais-1E293B?style=flat-square)](README.fr.md)
[![Deutsch](https://img.shields.io/badge/Sprache-Deutsch-0F766E?style=flat-square)](README.de.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)](#build--einrichtung)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#technologie-stack)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#technologie-stack)
[![Encryption](https://img.shields.io/badge/Vault-AES--256--GCM-0F766E?style=flat-square)](#datenschutz--sicherheit)
[![License](https://img.shields.io/badge/License-GPL--3.0-1E293B?style=flat-square)](LICENSE)

[App herunterladen](#-uni-down-herunterladen) · [Vorschau](#-app-vorschau) · [Funktionen](#-hauptfunktionen) · [Datenschutz](#-datenschutz--sicherheit) · [Build](#-build--einrichtung)

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 📥 UNI-Down herunterladen

| Methode | Ideal für | So bekommst du die App |
| :--- | :--- | :--- |
| **GitHub Releases (APK)** | Direkte Installation ab Android 8.0 | Lade die `universal`-APK (oder `arm64-v8a` / `armeabi-v7a`) im Tab **Releases** herunter und installiere sie. |
| **F-Droid** | Automatische FOSS-Updates | Vorbereitet mit `fastlane/`-Metadaten, `GPL-3.0`-Lizenz und reproduzierbaren Builds (`dependenciesInfo` deaktiviert). |
| **Aus dem Quellcode bauen** | Entwickler & Überprüfung | Repository klonen und `./gradlew assembleRelease` ausführen (siehe [Build & Einrichtung](#-build--einrichtung)). |

> **Tipp:** Aktiviere beim manuellen Installieren **Unbekannte Apps installieren** für deinen Browser oder Dateimanager. Wähle `arm64-v8a` für moderne Smartphones oder `universal` im Zweifelsfall.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🎬 App-Vorschau

| Suche & Qualitätsauswahl | Downloads & Warteschlangenfilter |
| :---: | :---: |
| <img src="docs/media/01-search-extract.gif" width="260" alt="Search and Extraction" /><br><sub>Link einfügen oder Verlauf wählen · Extrahiert MP4, HD + Audio & M4A</sub> | <img src="docs/media/02-downloads-ffmpeg.gif" width="260" alt="Downloads and Queue Filters" /><br><sub>Live-Fortschritt · Filter für Alle, Aktiv, Fertig & Fehlgeschlagen</sub> |

| Meine Dateien & Tresor | Media3-Player & Einstellungen |
| :---: | :---: |
| <img src="docs/media/03-vault-files.gif" width="260" alt="My Files and Vault" /><br><sub>Smarte Kategorien · Mehrfachauswahl für Tresor, Verschieben & Löschen</sub> | <img src="docs/media/04-player-editors.gif" width="260" alt="Media3 Player and Settings" /><br><sub>Integrierter Media3-Videoplayer mit Steuerung, Teilen & Datenschutz</sub> |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## ✨ Hauptfunktionen

- **Extraktor-Engine:** Eingebettetes **yt-dlp**, Direktlinks, **HLS (`.m3u8`)**, **DASH (`.mpd`)**, **Instagram**-Extraktor, werbeblockierender **Stream-Sniffer-Browser** & automatische URL-Tracking-Bereinigung.
- **Schwebendes Share-Sheet & Quick Tile:** Wähle Qualität, **320-kbps-MP3 mit Cover-Art**, Zeitbereichs-Clip (`mm:ss`) oder **Direkt in Tresor**, ohne die Quell-App zu verlassen.
- **Paralleler Download-Manager:** 4-Chunk-Downloads, Speed-Limit, Dateinamen-Vorlagen, öffentlicher/SD-Ordner (**SAF**), **SponsorBlock**, Kapitel-Splitting, Nacht-Zeitplan & **FFmpegKit**-Muxing.
- **Dateimanager & Tresor:** Kategorien, **ZIP**-Komprimierung/Entpacken, Duplikatsuche, Audiorecorder und **AES-256-GCM**-Tresor mit Biometrie- und PIN-Schutz.
- **Player, Viewer & Editoren:** **Media3** mit PiP & Gesten, Viewer für **PDF, Office, GIF & Markdown**, sowie Offline-Video-Trimmer/GIF-Konverter (FFmpeg) und Bildeditor.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🛡️ Datenschutz & Sicherheit

| Schutzebene | Umsetzung |
| :--- | :--- |
| **Tresor-Verschlüsselung** | `AES-256-GCM` über Android Keystore (`VaultCryptoHelper`) |
| **Sitzungs-Isolation** | Keystore-verschlüsselte `InstagramSessionStore` & `SiteCookieStore` |
| **Metadaten-Bereinigung** | Automatisches Entfernen von **EXIF- & GPS-Daten** aus JPEGs |
| **Galerie-Isolation** | `.nomedia`-Unterstützung für private Downloads |
| **Bildschirmschutz** | `FLAG_SECURE` gegen Screenshots und Vorschauen im App-Umschalter |
| **Ein-Klick-Bereinigung** | Löscht Cookies, Sitzungen und temporäre Caches sofort |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🧰 Technologie-Stack

- **UI:** Jetpack Compose (BOM `2026.06.00`), Material 3, Navigation Compose, Coil
- **Medien:** AndroidX Media3 (`1.11.1`), FFmpegKit Full (`8.1.9`)
- **Netzwerk & Extraktion:** `youtubedl-android` (`0.18.1`), OkHttp (`4.12.0`), Retrofit (`2.11.0`), Gson (`2.12.1`)
- **Speicher & Sicherheit:** Room (`2.8.5` + KSP), WorkManager (`2.10.0`), Android Keystore, Biometric (`1.1.0`)

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🚀 Build & Einrichtung

```bash
# Unit-Tests ausführen
./gradlew testDebugUnitTest

# Debug-APK bauen
./gradlew assembleDebug

# Release-APK bauen
./gradlew assembleRelease
```
