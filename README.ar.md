<div align="center" dir="rtl">

# UNI-Down

**محمّل الوسائط الشامل، والخزنة المشفرة، والمشغّل، واستوديو التحرير لنظام أندرويد**

[![English](https://img.shields.io/badge/Lang-English-1E293B?style=flat-square)](README.md)
[![العربية](https://img.shields.io/badge/%D8%A7%D9%84%D9%84%D8%BA%D8%A9-%D8%A7%D9%84%D8%B9%D8%B1%D8%A8%D9%8A%D8%A9-0F766E?style=flat-square)](README.ar.md)
[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-1E293B?style=flat-square)](README.es.md)
[![Français](https://img.shields.io/badge/Langue-Fran%C3%A7ais-1E293B?style=flat-square)](README.fr.md)
[![Deutsch](https://img.shields.io/badge/Sprache-Deutsch-1E293B?style=flat-square)](README.de.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)](#-%D8%A7%D9%84%D8%A8%D9%86%D8%A7%D8%A1-%D9%88%D8%A7%D9%84%D8%A5%D8%B9%D8%AF%D8%A7%D8%AF)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#-%D8%A7%D9%84%D8%AA%D9%82%D9%86%D9%8A%D8%A7%D8%AA-%D8%A7%D9%84%D9%85%D8%B3%D8%AA%D8%AE%D8%AF%D9%85%D8%A9)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#-%D8%A7%D9%84%D8%AA%D9%82%D9%86%D9%8A%D8%A7%D8%AA-%D8%A7%D9%84%D9%85%D8%B3%D8%AA%D8%AE%D8%AF%D9%85%D8%A9)
[![Encryption](https://img.shields.io/badge/Vault-AES--256--GCM-0F766E?style=flat-square)](#-%D8%A7%D9%84%D8%AE%D8%B5%D9%88%D8%B5%D9%8A%D8%A9-%D9%88%D8%A7%D9%84%D8%A3%D9%85%D8%A7%D9%86)
[![License](https://img.shields.io/badge/License-GPL--3.0-1E293B?style=flat-square)](LICENSE)

[الحصول على التطبيق](#-الحصول-على-uni-down) · [معرض التطبيق](#-معرض-التطبيق) · [المميزات](#-المميزات-الأساسية) · [الخصوصية والأمان](#-الخصوصية-والأمان) · [البناء والإعداد](#-البناء-والإعداد)

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## 📥 الحصول على UNI-Down

| الطريقة | الأنسب لـ | كيفية التثبيت |
| :--- | :--- | :--- |
| **إصدارات GitHub (APK)** | التثبيت المباشر على Android 8.0+ | نزّل ملف `universal` APK (أو `arm64-v8a` / `armeabi-v7a`) من تبويب **Releases** وثبّته على جهازك. |
| **F-Droid** | التحديثات التلقائية المفتوحة المصدر | المشروع مهيّأ بالكامل ببيانات `fastlane/` ورخصة `GPL-3.0` وبناء قابل للتحقق لنشره على F-Droid. |
| **البناء من المصدر** | المطورين والتحقق من الكود | انسخ المستودع وشغّل `./gradlew assembleRelease` (راجع [البناء والإعداد](#-البناء-والإعداد)). |

> **ملاحظة:** فعّل خيار **تثبيت التطبيقات غير المعروفة** للمتصفح أو مدير الملفات عند التثبيت اليدوي، واختر `arm64-v8a` للهواتف الحديثة أو `universal` إذا لم تكن متأكداً.

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## 🎬 معرض التطبيق

</div>

| البحث واستخراج الجودات المتعددة | التحميلات وفلاتر قائمة الانتظار |
| :---: | :---: |
| <img src="docs/media/01-search-extract.gif" width="260" alt="Search and Extraction" /><br><sub>ألصق أي رابط أو اختر من الروابط الأخيرة · استخراج MP4 ودمج HD والصوت</sub> | <img src="docs/media/02-downloads-ffmpeg.gif" width="260" alt="Downloads and Queue Filters" /><br><sub>متابعة التحميل المباشر · تصفية حسب الكل، النشط، المكتمل، والفاشل</sub> |

| ملفاتي والخزنة الخاصة | مشغّل Media3 والإعدادات |
| :---: | :---: |
| <img src="docs/media/03-vault-files.gif" width="260" alt="My Files and Vault" /><br><sub>تصنيفات ذكية · تحديد متعدد لقفل الخزنة أو النقل أو الحذف</sub> | <img src="docs/media/04-player-editors.gif" width="260" alt="Media3 Player and Settings" /><br><sub>مشغّل Media3 مدمج مع عناصر التحكم والمشاركة وإعدادات الخصوصية</sub> |

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## ✨ المميزات الأساسية

### 🔍 محرك البحث والاستخراج
- **دعم متعدد المنصات:** استخراج الفيديو والصوت والفصول والترجمات عبر **yt-dlp** المدمج، والروابط المباشرة، و**HLS (`.m3u8`)** و**DASH (`.mpd`)**.
- **نافذة المشاركة العائمة ولوحة الإعدادات السريعة:** اختر الجودة أو **MP3 (320 kbps) مع الغلاف** أو **قص مقطع** أو **حفظ في الخزنة** مباشرة فوق التطبيق الحالي، أو افتح من **Quick Settings Tile**.
- **متصفح التقاط البث المدمج:** متصفح مع مانع إعلانات يلتقط روابط `.m3u8` و`.mpd` و`.mp4` الحية من المواقع المحمية.
- **تنظيف روابط التتبع:** إزالة معاملات التتبع (`?si=`, `?igsh=`, `utm_*`, `fbclid`) تلقائياً عند اللصق أو المشاركة.

### ⚡ مدير تحميلات فائق السرعة
- **التجزئة المتوازية والتحكم بالسرعة:** تقسيم البث مع حد سرعة قابل للتخصيص وقوالب تسمية الملفات وحفظ مباشر في **مجلد عام / SD (SAF)**.
- **الجدولة الليلية وSponsorBlock:** إيقاف/استئناف الكل، جدولة التحميل الليلي عبر Wi-Fi، تخطي مقاطع الرعاة، وتقسيم الفصول تلقائياً عبر **FFmpegKit**.

### 📁 مدير الملفات والخزنة المشفرة
- **تصنيفات ذكية:** المجلدات، الفيديو، الصوت، الصور، المستندات، الأرشيف، وسلة المهملات.
- **أدوات متقدمة:** إنشاء مجلدات، إعادة تسمية، نقل، نسخ، ضغط وفك ضغط **ZIP**، كشف الملفات المكررة، وتسجيل الصوت.
- **الخزنة الخاصة:** تشفير متدفق **AES-256-GCM** محمي بالبصمة ورمز PIN.

### 🎞️ المشغّل المدمج والعارضات والمحررات
- **مشغّل Media3:** يدعم MP4 وHLS وDASH ووضع **صورة داخل صورة (PiP)** وإيماءات السطوع وكتم الصوت.
- **عارضات المستندات:** قراءة ملفات **PDF** و**Office** و**GIF** والنصوص و**Markdown**.
- **محررات بدون إنترنت:** قص الفيديو أو تحويله إلى GIF عبر **FFmpegMuxer**، وتعديل الصور بالفلاتر.

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## 🛡️ الخصوصية والأمان

| طبقة الحماية | آلية التنفيذ |
| :--- | :--- |
| **تشفير الخزنة** | تشفير `AES-256-GCM` مدعوم بمخزن مفاتيح أندرويد (`VaultCryptoHelper`) |
| **عزل الجلسات والكوكيز** | تخزين مشفر لجلسات إنستغرام والمواقع عبر Android Keystore |
| **إزالة البيانات الوصفية** | مسح بيانات **EXIF وGPS** تلقائياً من صور JPEG |
| **العزل عن المعرض** | دعم `.nomedia` لإخفاء التنزيلات الخاصة عن معرض الجهاز |
| **حماية الشاشة** | تفعيل `FLAG_SECURE` لمنع لقطات الشاشة وإخفاء المعاينة في التطبيقات الأخيرة |
| **مسح الخصوصية بضغطة واحدة** | مسح فوري للكوكيز والجلسات والملفات المؤقتة من الإعدادات |

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## 🧰 التقنيات المستخدمة

| الطبقة | المكتبات |
| :--- | :--- |
| **الواجهة والتنقل** | Jetpack Compose (`2026.06.00`), Material 3, Navigation Compose, Coil + Coil GIF |
| **الوسائط والمعالجة** | AndroidX Media3 (`1.11.1`), FFmpegKit Full (`8.1.9`) |
| **الاستخراج والشبكة** | `youtubedl-android` (`0.18.1`), OkHttp (`4.12.0`), Retrofit (`2.11.0`), Gson (`2.12.1`) |
| **التخزين والخلفية** | Room (`2.8.5` + KSP), WorkManager (`2.10.0`), Kotlin Coroutines (`1.10.1`) |
| **الأمان** | Android Keystore (`AES-256-GCM`), AndroidX Biometric (`1.1.0`) |

</div>

<p align="center"><img src="docs/media/divider.svg" width="100%" height="12" alt="divider" /></p>

<div dir="rtl">

## 🚀 البناء والإعداد

```bash
# تشغيل اختبارات الوحدة
./gradlew testDebugUnitTest

# بناء نسخة Debug
./gradlew assembleDebug

# بناء نسخة Release
./gradlew assembleRelease
```

</div>
