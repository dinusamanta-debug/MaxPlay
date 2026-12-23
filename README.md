# MaxPlay — All-Format Video Player (Android)

An MX Player–inspired native Android video player built with Kotlin, Material 3, and **LibVLC (`3.6.5`)**.

## Features
- **Automatic Video Sync on Launch:** Scans both `MediaStore` and storage directories (plus live `ContentObserver` updates) to list all videos organized by **Folders**, **All Videos**, and **Recent**.
- **All-Format Playback (LibVLC):** Supports `MP4`, `MKV`, `AVI`, `MOV`, `FLV`, `WMV`, `WEBM`, `3GP`, `TS`, `M2TS`, `VOB`, `MPG`, `MPEG`, `RMVB`, `DIVX`, `HEVC/H.265`, `AC3`, `DTS`, `EAC3`, `TrueHD`, `FLAC`, and more.
- **MX-Style Gestures:**
  - Left vertical swipe: Brightness
  - Right vertical swipe: Volume (`0%–200%` with LibVLC boost)
  - Horizontal swipe: Seek preview
  - Double-tap left/right: `-10s` / `+10s`
  - Double-tap center: Play / Pause
  - Pinch-to-zoom: Fit / Crop toggle
- **Decoder Switching:** Live `HW` / `HW+` / `SW` decoder chip with automatic fallback to `SW` when hardware decoding fails.
- **Subtitles & Audio Tracks:** Auto-detects nearby `.srt`, `.ass`, `.ssa`, `.vtt`, `.sub` files, supports external file picker, embedded track switching, and audio/subtitle delay sync.
- **Player Controls:** Screen lock, rotation toggle, playback speed (`0.25x`–`4.0x`), aspect ratios (`Best Fit`, `Crop/Fill`, `Stretch`, `16:9`, `4:3`, `Zoom 130%`), Picture-in-Picture (PiP), sleep timer, playlist queue, auto-next, and resume from last position.

## Install APK
Download `MaxPlay-v1.0.0-debug.apk` from the **Releases** page, open it on your Android phone (Android 7.0+), allow "Install unknown apps" if prompted, and grant video storage permission on first launch.

## Build from Source
Requires JDK 17+, Android SDK (`compileSdk 35`), and Gradle 8.8+.
```bash
gradle assembleDebug
```
The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
