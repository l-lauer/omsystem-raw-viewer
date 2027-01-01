# ORF / Multi-RAW Viewer für Android

[English](README.md) | **Deutsch**

Ein schneller, schlanker und zu 100 % offline laufender Android-RAW-Viewer und Dateibrowser für **Olympus & OM System (`.ORF`)** sowie **Nikon (`.NEF`, `.NRW`), Panasonic/Leica (`.RW2`, `.RWL`), Sony (`.ARW`), Canon (`.CR2`, `.CR3`), Fujifilm (`.RAF`), Pentax (`.PEF`), Samsung (`.SRW`) und `.DNG`**.

Android zeigt in den meisten Dateimanagern und Galerien keine Vorschauen für Kamera-RAW-Dateien an. **ORF Viewer** extrahiert die eingebetteten hochauflösenden JPEG-Vorschauen direkt aus deinen RAW-Dateien (inkl. automatischer EXIF-Orientierungskorrektur), sodass du deine Aufnahmen direkt vom internen Speicher oder von USB-OTG-SD-Karten durchsuchen, prüfen, teilen, exportieren, übertragen und aussortieren kannst.

---

## Vorschau

| Ordner- & `.ORF`-Grid | EXIF-Infos (OM-1) | Als JPG / RAW teilen | Mit Lightroom öffnen |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/01-grid.jpg" width="210" alt="Ordner- und ORF-Rasteransicht" /> | <img src="docs/screenshots/02-exif.jpg" width="210" alt="EXIF-Bildinformationen einer OM-1 ORF-Datei" /> | <img src="docs/screenshots/03-share.jpg" width="210" alt="Vorschau als JPG oder Original-ORF teilen" /> | <img src="docs/screenshots/04-open-with.jpg" width="210" alt="ORF direkt mit Lightroom oder anderen Apps öffnen" /> |

---

## Download

[![Aktuelle APK herunterladen](https://img.shields.io/badge/Download-APK%20v1.3.0-1565C0?style=for-the-badge&logo=android&logoColor=white)](https://github.com/l-lauer/omsystem-raw-viewer/releases/latest)

- **Aktuelles Release:** [GitHub Releases](https://github.com/l-lauer/omsystem-raw-viewer/releases/latest)
- **Direkter APK-Download:** [`ORF-Viewer-v1.3.0.apk`](https://github.com/l-lauer/omsystem-raw-viewer/releases/download/v1.3.0/ORF-Viewer-v1.3.0.apk)
- **Voraussetzung:** Android 11 (API 30) oder neuer

### Installation
1. Lade `ORF-Viewer-v1.3.0.apk` auf dein Android-Smartphone herunter.
2. Öffne die `.apk`-Datei und erlaube bei Bedarf die Installation aus deinem Browser/Dateimanager.
3. Starte **ORF Viewer** und erteile den **Zugriff auf alle Dateien** (`MANAGE_EXTERNAL_STORAGE`), damit Ordner und SD-Karten gelesen werden können.
4. *(Optional)* Tippe in deinem Android-Dateimanager auf eine `.ORF`-Datei und wähle **ORF Viewer → Immer**, um die App als Standard-Viewer festzulegen.

---

## Funktionen

- **Multi-RAW-Vorschau (12 RAW-Formate):** Schnelle eingebettete JPEG-Vorschau-Extraktion für **OM System / Olympus** (`.ORF`, inkl. 16-Byte-`OM SYSTEM`-MakerNote bei OM-1/OM-5), **Nikon** (`.NEF`, `.NRW`), **Panasonic / Leica** (`.RW2`, `.RWL`), **Sony** (`.ARW`), **Canon** (`.CR2` inkl. `SOF3`-Filterung & `.CR3` ISOBMFF-Container), **Fujifilm** (`.RAF`), **Pentax** (`.PEF`), **Samsung** (`.SRW`) und **`.DNG`** — jeweils mit eigenem Format-Badge (`ORF`, `NEF`, `CR3`, `RW2`, …) — sowie `.JPG`, `.PNG` und `.WEBP`.
- **EXIF-Orientierung & Metadaten:** Dreht Hochformat-Aufnahmen automatisch richtig und zeigt Kamera, Objektiv, Brennweite, Blende, Belichtungszeit, ISO, Auflösung, Aufnahmedatum und Pfad im EXIF-Info-Sheet an.
- **Ordner-, SD-Karten- & USB-OTG-Browser:** Ausklappbare Seitenleiste gegliedert in **Intern** (`Interner Speicher`, `DCIM`, `Pictures`, `Download`) und **Extern (USB / SD)** mit eingerückten Medien-Unterordnern, automatischer USB-C-OTG-Kartenleser-Erkennung & Auto-Start, klickbarer **Breadcrumb-Pfadleiste** sowie schlanker ziehbarer **Fast-Scrollbar** für große Fotobestände.
- **Flüssige Performance & Caching:** Komplett asynchrones Ordner-Laden (`Dispatchers.IO`), USB-schonendes paralleles Lesen und lokaler Thumbnail-Disk-Cache für flüssiges Scrollen durch tausende Bilder.
- **Raster- & Listenansicht:** Direkt umschaltbar zwischen Kachel-Grid und kompakter Listenansicht mit Dateigröße und Änderungsdatum.
- **Filter & Sortierung:** Eigenes Filtermenü mit Häkchen für Dateitypen (`RAW`, `JPEG`, `PNG/WebP`) — inkl. **„Nur RAW“**-Schnellwahl zum Ausblenden von `.JPG`-Duplikaten bei RAW+JPG — sowie Sortierung nach Datum, Name oder Größe.
- **Vollbild-Viewer mit Wischen & Zoom:** Flüssiges Blättern per Wischen (`HorizontalPager`), Pinch-to-Zoom, Doppeltipp-Zoom und Einmal-Tipp zum Ausblenden der Menüleisten.
- **Teilen & Export:** Vorschau als `.JPG` teilen (WhatsApp, Instagram, Signal), Original-`.ORF`-RAWs teilen (Lightroom, Quick Share, Drive) oder `.JPG`-Kopien exportieren.
- **SD-Karte → Interner Speicher:** Original-`.ORF`/`.JPG`-Dateien oder `.JPG`-Vorschauen direkt von USB-OTG-SD-Karten in einen frei wählbaren Zielordner kopieren (interaktiver **Ordner-Picker** inkl. **Neuer Ordner**), mit Konflikt-Prüfung (**Als Kopie „(2)“** / **Überschreiben** / **Überspringen**) und optionaler Nachfrage zum **Löschen der Originale auf der SD-Karte** nach erfolgreichem Kopieren.
- **Mehrfachauswahl mit Drag-to-Select:** Langes Drücken und Ziehen über mehrere Bilder (inkl. automatischem Rand-Scrollen) zum schnellen gesammelten Teilen, Exportieren oder Löschen.
- **Anpassbares Design:** Automatischer Hell-/Dunkelmodus, 5 Farbakzent-Paletten + Material You (ab Android 12), Nachtblau- oder AMOLED-Schwarz-Hintergrund sowie ein optimiertes **Monochrome-Icon** für Nothing OS / Material You Themed Icons.
- **100 % Offline & Datenschutzfreundlich:** Keine `INTERNET`-Berechtigung, kein Tracking, keine Cloud.
- **Zweisprachig (DE & EN):** Passt sich automatisch an die Systemsprache an (inkl. Android-13-Einzelapp-Sprachwahl).

---

## Selbst bauen

Voraussetzungen: **JDK 17+**, **Android SDK (API 35, Build-Tools 35.0.0)**.

```bash
git clone https://github.com/l-lauer/omsystem-raw-viewer.git
cd omsystem-raw-viewer
./gradlew assembleDebug
```

Signierte Release-APK bauen:
```bash
ORF_KEYSTORE_PATH=/pfad/zum/keystore.jks \
ORF_KEYSTORE_PASSWORD=... \
ORF_KEY_ALIAS=... \
ORF_KEY_PASSWORD=... \
./gradlew assembleRelease
```

---

## Lizenz

Veröffentlicht unter der [GNU General Public License v3.0](LICENSE).

