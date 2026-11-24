<div align="center">

# UNI-Down

**Téléchargeur média privé tout-en-un, coffre-fort chiffré, lecteur et studio pour Android**

[![English](https://img.shields.io/badge/Lang-English-1E293B?style=flat-square)](README.md)
[![العربية](https://img.shields.io/badge/%D8%A7%D9%84%D9%84%D8%BA%D8%A9-%D8%A7%D9%84%D8%B9%D8%B1%D8%A8%D9%8A%D8%A9-1E293B?style=flat-square)](README.ar.md)
[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-1E293B?style=flat-square)](README.es.md)
[![Français](https://img.shields.io/badge/Langue-Fran%C3%A7ais-0F766E?style=flat-square)](README.fr.md)
[![Deutsch](https://img.shields.io/badge/Sprache-Deutsch-1E293B?style=flat-square)](README.de.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)](#compilation-et-configuration)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#technologies)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#technologies)
[![Encryption](https://img.shields.io/badge/Vault-AES--256--GCM-0F766E?style=flat-square)](#confidentialité-et-sécurité)
[![License](https://img.shields.io/badge/License-GPL--3.0-1E293B?style=flat-square)](LICENSE)

[Obtenir l'app](#-obtenir-uni-down) · [Aperçu](#-aperçu-de-lapp) · [Fonctionnalités](#-fonctionnalités-clés) · [Confidentialité](#-confidentialité-et-sécurité) · [Compilation](#-compilation-et-configuration)

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 📥 Obtenir UNI-Down

| Méthode | Idéal pour | Comment l'obtenir |
| :--- | :--- | :--- |
| **GitHub Releases (APK)** | Installation directe sur Android 8.0+ | Téléchargez l'APK `universal` (ou `arm64-v8a` / `armeabi-v7a`) depuis l'onglet **Releases** et installez-le. |
| **F-Droid** | Mises à jour FOSS automatiques | Préparé avec les métadonnées `fastlane/`, la licence `GPL-3.0` et des builds reproductibles (`dependenciesInfo` désactivé) pour F-Droid. |
| **Compiler depuis les sources** | Développeurs et vérification | Clonez le dépôt et exécutez `./gradlew assembleRelease` (voir [Compilation et Configuration](#-compilation-et-configuration)). |

> **Astuce :** Autorisez l'installation d'**applications inconnues** pour votre navigateur ou gestionnaire de fichiers lors de l'installation manuelle. Choisissez `arm64-v8a` pour les appareils récents, ou `universal` en cas de doute.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🎬 Aperçu de l'App

| Recherche et extraction multi-qualité | Téléchargements et filtres |
| :---: | :---: |
| <img src="docs/media/01-search-extract.gif" width="260" alt="Search and Extraction" /><br><sub>Collez un lien ou choisissez un lien récent · Extrait MP4, HD + Audio et M4A</sub> | <img src="docs/media/02-downloads-ffmpeg.gif" width="260" alt="Downloads and Queue Filters" /><br><sub>Suivi en direct · Filtrer par Tous, Actifs, Terminés et Échoués</sub> |

| Mes fichiers et coffre-fort | Lecteur Media3 et paramètres |
| :---: | :---: |
| <img src="docs/media/03-vault-files.gif" width="260" alt="My Files and Vault" /><br><sub>Catégories intelligentes · Actions groupées pour coffre-fort, déplacer et supprimer</sub> | <img src="docs/media/04-player-editors.gif" width="260" alt="Media3 Player and Settings" /><br><sub>Lecteur vidéo Media3 intégré avec contrôles, partage et confidentialité</sub> |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## ✨ Fonctionnalités Clés

- **Moteur d'extraction :** **yt-dlp** intégré, liens directs, **HLS (`.m3u8`)**, **DASH (`.mpd`)**, moteur **Instagram**, navigateur **Stream-Sniffer** avec bloqueur de pub et suppression des traceurs d'URL.
- **Feuille de partage flottante & Tuile rapide :** Choisissez la qualité, **MP3 320 kbps avec pochette**, découpage temporel (`mm:ss`) ou **Enregistrer dans le coffre** sans quitter l'application source.
- **Gestionnaire parallèle :** Découpage en 4 segments, limiteur de vitesse, modèles de noms, dossier public/SD (**SAF**), **SponsorBlock**, découpage par chapitres, planification nocturne Wi-Fi et fusion **FFmpegKit**.
- **Gestionnaire de fichiers & coffre-fort :** Catégories intelligentes, compression/extraction **ZIP**, détection de doublons, enregistreur audio et chiffrement **AES-256-GCM** protégé par biométrie et PIN.
- **Lecteur, visionneuses & éditeurs :** **Media3** avec PiP et gestes, visionneuses **PDF, Office, GIF et Markdown**, découpage vidéo/GIF via FFmpeg et éditeur d'images hors ligne.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🛡️ Confidentialité et Sécurité

| Couche de protection | Implémentation |
| :--- | :--- |
| **Chiffrement du coffre-fort** | `AES-256-GCM` géré par Android Keystore (`VaultCryptoHelper`) |
| **Isolation des sessions** | `InstagramSessionStore` et `SiteCookieStore` chiffrés via Keystore |
| **Suppression des métadonnées** | Suppression automatique des données **EXIF et GPS** des JPEG |
| **Isolation de la galerie** | Support `.nomedia` pour masquer les fichiers privés |
| **Protection d'écran** | `FLAG_SECURE` pour bloquer les captures et masquer l'aperçu |
| **Effacement en un geste** | Supprime cookies, sessions et caches temporaires depuis les paramètres |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🧰 Technologies

- **UI :** Jetpack Compose (BOM `2026.06.00`), Material 3, Navigation Compose, Coil
- **Média :** AndroidX Media3 (`1.11.1`), FFmpegKit Full (`8.1.9`)
- **Réseau & extraction :** `youtubedl-android` (`0.18.1`), OkHttp (`4.12.0`), Retrofit (`2.11.0`), Gson (`2.12.1`)
- **Stockage & sécurité :** Room (`2.8.5` + KSP), WorkManager (`2.10.0`), Android Keystore, Biometric (`1.1.0`)

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🚀 Compilation et Configuration

```bash
# Exécuter les tests unitaires
./gradlew testDebugUnitTest

# Compiler l'APK Debug
./gradlew assembleDebug

# Compiler l'APK Release
./gradlew assembleRelease
```
