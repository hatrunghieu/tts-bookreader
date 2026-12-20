# tts-bookreader (TTS BookReader)

Native Android EPUB ebook reader with direct on-device **Microsoft Edge TTS** neural audiobook playback.

> Ứng dụng đọc truyện EPUB trên Android hỗ trợ nghe audio mượt mà thông qua giọng đọc AI miễn phí của Microsoft Edge TTS (hỗ trợ song ngữ **English / Tiếng Việt**).

## Download

Download the latest installable Android APK from [GitHub Releases](https://github.com/hatrunghieu/tts-bookreader/releases/latest).

## Features

- **EPUB 2 & EPUB 3 Import**: Parses `META-INF/container.xml`, OPF metadata, cover artwork, `nav.xhtml` (EPUB 3) & `toc.ncx` (EPUB 2), and `<br>`-separated paragraphs.
- **Direct Edge TTS v2 Client**: Connects directly on-device over WebSocket (`api.msedgeservices.com` primary with automatic fallback to `speech.platform.bing.com`), implements `Sec-MS-GEC` v2 tokens with clock-skew adjustment, and includes a 15-second inactivity watchdog.
- **Gapless Continuous Playback**:
  - Uses an ExoPlayer playlist queue with rolling lookahead (up to 8 paragraphs queued ahead).
  - Bounded parallel prefetching (`Semaphore(3)`) with single-flight deduplication and 200 MB LRU disk cache.
  - Rate/pitch-independent caching — adjust speed (`0.5x–2.0x`) and pitch (`-20Hz–+20Hz`) instantly via ExoPlayer without re-synthesizing audio.
  - Automatically skips symbol-only lines (`***`, `---`, `...`).
- **Background Audio & Media Controls**: Media3 `MediaSessionService` with `MediaController` binding, lockscreen/notification/headset controls, and sleep timer (15m / 30m / 60m / end of chapter).
- **Comfortable Reading UI**: Jetpack Compose + Material 3, paragraph highlight & auto-scroll, searchable Table of Contents, 4 themes (`Light`, `Sepia`, `Dark`, `AMOLED`), adjustable font size & line spacing.
- **Bilingual UI**: Switch between **System**, **English**, and **Tiếng Việt** directly in Settings.
- **Voice Preview**: Isolated preview playback for any of the 300+ Edge TTS voices.

## Tech Stack

- **Language**: Kotlin 2.0.21
- **UI**: Jetpack Compose, Material 3, Navigation Compose, Coil
- **Media**: AndroidX Media3 (ExoPlayer, MediaSession, MediaController)
- **Persistence**: Room (library metadata & reading progress), DataStore Preferences
- **Networking & Parsing**: OkHttp 4.12, Jsoup 1.18
- **Target**: Android 8.0+ (minSdk 26, compileSdk / targetSdk 35)

## Build & Test

Requires JDK 17 and Android SDK (API 35, Build-Tools 35.0.0).

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Run unit tests including live Edge TTS smoke test
./gradlew testDebugUnitTest -DrunLiveTtsTest=true

# Build debug APK
./gradlew assembleDebug

# Build signed release APK
./gradlew assembleRelease
```

Output APKs:
- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release.apk`

## License

MIT License — see [LICENSE](LICENSE).
