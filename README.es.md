<div align="center">

# UNI-Down

**Descargador de medios privado todo en uno, bóveda cifrada, reproductor y estudio para Android**

[![English](https://img.shields.io/badge/Lang-English-1E293B?style=flat-square)](README.md)
[![العربية](https://img.shields.io/badge/%D8%A7%D9%84%D9%84%D8%BA%D8%A9-%D8%A7%D9%84%D8%B9%D8%B1%D8%A8%D9%8A%D8%A9-1E293B?style=flat-square)](README.ar.md)
[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-0F766E?style=flat-square)](README.es.md)
[![Français](https://img.shields.io/badge/Langue-Fran%C3%A7ais-1E293B?style=flat-square)](README.fr.md)
[![Deutsch](https://img.shields.io/badge/Sprache-Deutsch-1E293B?style=flat-square)](README.de.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)](#compilación-y-configuración)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#tecnologías)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#tecnologías)
[![Encryption](https://img.shields.io/badge/Vault-AES--256--GCM-0F766E?style=flat-square)](#privacidad-y-seguridad)
[![License](https://img.shields.io/badge/License-GPL--3.0-1E293B?style=flat-square)](LICENSE)

[Obtener la App](#-obtener-uni-down) · [Galería](#-galería-de-la-app) · [Funciones](#-funciones-principales) · [Privacidad](#-privacidad-y-seguridad) · [Compilación](#-compilación-y-configuración)

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 📥 Obtener UNI-Down

| Método | Ideal para | Cómo obtenerlo |
| :--- | :--- | :--- |
| **GitHub Releases (APK)** | Instalación directa en Android 8.0+ | Descarga el APK `universal` (o `arm64-v8a` / `armeabi-v7a`) desde la pestaña **Releases** e instálalo en tu dispositivo. |
| **F-Droid** | Actualizaciones automáticas FOSS | Configurado con metadatos `fastlane/`, licencia `GPL-3.0` y compilación reproducible (`dependenciesInfo` desactivado) para F-Droid. |
| **Compilar desde el código** | Desarrolladores y verificación | Clona el repositorio y ejecuta `./gradlew assembleRelease` (ver [Compilación y Configuración](#-compilación-y-configuración)). |

> **Consejo:** Activa **Instalar aplicaciones desconocidas** en tu navegador o gestor de archivos si instalas el APK manualmente. Elige `arm64-v8a` para teléfonos modernos o `universal` si tienes dudas.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🎬 Galería de la App

| Búsqueda y extracción multicalidad | Descargas y filtros de cola |
| :---: | :---: |
| <img src="docs/media/01-search-extract.gif" width="260" alt="Search and Extraction" /><br><sub>Pega cualquier enlace o elige uno reciente · Extrae MP4, HD + Audio y M4A</sub> | <img src="docs/media/02-downloads-ffmpeg.gif" width="260" alt="Downloads and Queue Filters" /><br><sub>Progreso en vivo · Filtra por Todos, Activos, Completados y Fallidos</sub> |

| Mis archivos y bóveda | Reproductor Media3 y ajustes |
| :---: | :---: |
| <img src="docs/media/03-vault-files.gif" width="260" alt="My Files and Vault" /><br><sub>Pestañas por categoría · Selección múltiple para bóveda, mover y eliminar</sub> | <img src="docs/media/04-player-editors.gif" width="260" alt="Media3 Player and Settings" /><br><sub>Reproductor Media3 integrado con controles, compartir, bloqueo y privacidad</sub> |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## ✨ Funciones Principales

- **Motor de extracción:** `yt-dlp` integrado, enlaces directos, **HLS (`.m3u8`)**, **DASH (`.mpd`)**, extractor dedicado para **Instagram**, navegador **Stream-Sniffer** con bloqueo de anuncios y limpiador automático de parámetros de rastreo.
- **Hoja flotante al compartir y Tile rápido:** Configura calidad, **MP3 320 kbps con carátula**, recorte de rango (`mm:ss`) o **Guardar en Bóveda** sin salir de la app original.
- **Gestor de descargas paralelo:** Fragmentación en 4 partes, límite de velocidad, plantillas de nombre, carpeta pública/SD (**SAF**), **SponsorBlock**, división por capítulos, horario nocturno Wi-Fi y fusión automática con **FFmpegKit**.
- **Gestor de archivos y bóveda cifrada:** Categorías inteligentes, compresión/extracción **ZIP**, detector de duplicados, grabadora de audio y bóveda **AES-256-GCM** protegida por biometría y PIN.
- **Reproductor, visores y editores:** **Media3** con PiP y gestos, visores de **PDF, Office, GIF y Markdown**, además de recorte de vídeo/GIF con FFmpeg y editor de imágenes sin conexión.

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🛡️ Privacidad y Seguridad

| Capa de protección | Implementación |
| :--- | :--- |
| **Cifrado de la bóveda** | `AES-256-GCM` respaldado por Android Keystore (`VaultCryptoHelper`) |
| **Aislamiento de sesiones** | `InstagramSessionStore` y `SiteCookieStore` cifrados con Keystore |
| **Eliminación de metadatos** | Limpieza automática de **EXIF y GPS** en imágenes JPEG |
| **Aislamiento de galería** | Soporte `.nomedia` para ocultar descargas privadas de la galería |
| **Privacidad de pantalla** | `FLAG_SECURE` para bloquear capturas y ocultar vistas previas |
| **Borrado rápido** | Elimina cookies, sesiones y cachés temporales con un toque |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🧰 Tecnologías

- **UI:** Jetpack Compose (BOM `2026.06.00`), Material 3, Navigation Compose, Coil
- **Multimedia:** AndroidX Media3 (`1.11.1`), FFmpegKit Full (`8.1.9`)
- **Red y extracción:** `youtubedl-android` (`0.18.1`), OkHttp (`4.12.0`), Retrofit (`2.11.0`), Gson (`2.12.1`)
- **Datos y seguridad:** Room (`2.8.5` + KSP), WorkManager (`2.10.0`), Android Keystore, Biometric (`1.1.0`)

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

## 🚀 Compilación y Configuración

```bash
# Ejecutar pruebas unitarias
./gradlew testDebugUnitTest

# Compilar APK Debug
./gradlew assembleDebug

# Compilar APK Release
./gradlew assembleRelease
```
