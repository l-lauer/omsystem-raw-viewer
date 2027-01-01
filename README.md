# ORF Viewer for Android

**English** | [Deutsch](README.de.md)

A fast, lightweight, 100% offline Android viewer and file browser for **Olympus & OM System `.ORF` RAW files** (including newer `OM SYSTEM` cameras like the **OM-1** and **OM-5** as well as classic Olympus bodies).

Android does not natively render `.ORF` previews in most file managers or galleries — **ORF Viewer** extracts the embedded full-resolution JPEG previews directly from `.ORF` files (with automatic EXIF orientation correction) so you can browse, inspect, share, export, and cull your shots straight from internal storage or SD cards.

---

## Preview

| Folder & `.ORF` Grid | EXIF Metadata (OM-1) | Share as JPG / RAW | Open with Lightroom |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/01-grid.jpg" width="210" alt="Folder and ORF grid view" /> | <img src="docs/screenshots/02-exif.jpg" width="210" alt="EXIF info sheet for OM-1 ORF" /> | <img src="docs/screenshots/03-share.jpg" width="210" alt="Share preview as JPG or original ORF" /> | <img src="docs/screenshots/04-open-with.jpg" width="210" alt="Open ORF with Lightroom and other apps" /> |

---

## Download

[![Download Latest APK](https://img.shields.io/badge/Download-APK%20v1.2.0-1565C0?style=for-the-badge&logo=android&logoColor=white)](https://github.com/l-lauer/omsystem-raw-viewer/releases/latest)

- **Latest Release:** [GitHub Releases](https://github.com/l-lauer/omsystem-raw-viewer/releases/latest)
- **Direct APK Download:** [`ORF-Viewer-v1.2.0.apk`](https://github.com/l-lauer/omsystem-raw-viewer/releases/download/v1.2.0/ORF-Viewer-v1.2.0.apk)
- **Requirements:** Android 11 (API 30) or newer

### Installation
1. Download `ORF-Viewer-v1.2.0.apk` on your Android device.
2. Open the downloaded `.apk` file and allow installation from your browser/file manager if prompted.
3. Launch **ORF Viewer** and grant **All files access** (`MANAGE_EXTERNAL_STORAGE`) so the app can browse folders and SD cards.
4. *(Optional)* Tap any `.ORF` file in your Android file manager and choose **ORF Viewer → Always** to set it as your default viewer.

---

## Features

- **Native `.ORF` Preview Rendering:** Supports both **OM System** (16-byte `OM SYSTEM\0\0\0` MakerNote, e.g. OM-1) and **Olympus** (`OLYMPUS\0` / `OLYMP\0`) `.ORF` files, plus `.JPG`, `.PNG`, `.WEBP`, and `.DNG`.
- **EXIF Orientation & Metadata:** Automatically rotates portrait shots and displays camera model, lens, focal length, aperture, shutter speed, ISO, resolution, capture date, and path in an EXIF info sheet.
- **Folder, SD Card & USB-OTG Browser:** Slide-out navigation drawer grouped into **Internal** (`Internal Storage`, `DCIM`, `Pictures`, `Download`) and **External (USB / SD)** with indented media subfolders, automatic USB-C OTG card reader detection & auto-launch, clickable **breadcrumb path bar**, and a slim draggable **fast-scrollbar** for large galleries.
- **Smooth Performance & Caching:** Fully asynchronous background directory loading (`Dispatchers.IO`), USB-friendly concurrent read throttling, and a local thumbnail disk cache so scrolling thousands of photos stays fluid.
- **Grid & List Views:** Switch seamlessly between thumbnail grid and detailed list view (file size & timestamp).
- **Filter & Sort:** Dedicated filter sheet with checkboxes for file types (`ORF`, `JPEG`, `PNG/WebP`, `DNG`) — ideal for hiding `.JPG` duplicates when shooting RAW+JPG — plus sorting by date, name, or size.
- **Full-Screen Swipe & Zoom Viewer:** Smooth horizontal swiping (`HorizontalPager`), pinch-to-zoom, double-tap zoom, and tap-to-hide UI chrome.
- **Share & Export:** Share `.ORF` previews as `.JPG` (WhatsApp, Instagram, Signal), share original `.ORF` RAW files (Lightroom, Quick Share, Drive), or export `.JPG` copies.
- **SD Card → Internal Storage Transfer:** Copy original `.ORF` / `.JPG` files or export `.JPG` previews from USB-OTG SD cards to any folder on your phone using the interactive **folder picker** (including **New folder**), duplicate conflict handling (**Save as copy `(2)`** / **Overwrite** / **Skip**), and an optional prompt to **delete originals from the SD card** after a successful copy.
- **Multi-Select & Drag-to-Select Batch Actions:** Long-press and drag across tiles or rows (with edge auto-scroll) to select multiple photos in one gesture for batch sharing, JPG export, or deletion.
- **Customizable Design:** Automatic system Light/Dark mode, 5 curated accent palettes + Material You dynamic colors (Android 12+), Night Blue or AMOLED Black dark background, and a dedicated **monochrome launcher icon** for Nothing OS / Material You themed icons.
- **100% Offline & Private:** No `INTERNET` permission, no analytics, no cloud uploads.
- **Bilingual:** Automatically follows your system language (**English** & **German**), with Android 13+ per-app language support.

---

## Build from Source

Requirements: **JDK 17+**, **Android SDK (API 35, Build-Tools 35.0.0)**.

```bash
git clone https://github.com/l-lauer/omsystem-raw-viewer.git
cd omsystem-raw-viewer
./gradlew assembleDebug
```

To build a signed release APK:
```bash
ORF_KEYSTORE_PATH=/path/to/keystore.jks \
ORF_KEYSTORE_PASSWORD=... \
ORF_KEY_ALIAS=... \
ORF_KEY_PASSWORD=... \
./gradlew assembleRelease
```

---

## License

Licensed under the [GNU General Public License v3.0](LICENSE).

