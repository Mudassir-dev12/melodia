<div align="center">
  <img src="asset/featureGraphic.png" width="800" alt="Melodia" />
  <h1>Melodia</h1>
  <p>A feature-rich YouTube Music client for Android and iOS built with Compose Multiplatform, including a lightweight <strong>Melodia Lite</strong> edition for low-RAM and low-storage devices.</p>
</div>

## Editions

- **Melodia (Full):** Complete experience with personalized home feed, audio effects & equalizer, Liquid Glass UI theme option, high-resolution artwork & caching, synced lyrics, SponsorBlock, and widgets.
- **Melodia Lite (`com.maxrave.simpmusic.lite`):** Side-by-side lightweight APK tuned for low-RAM & low-storage phones — disables Liquid Glass shaders/animations by default, enables smaller artwork loading, caps image memory/disk caches, reduces CursorWindow allocation, and disables Sentry crash reporting.

## Features ✨
- Play music from YouTube Music or YouTube without ads and in the background
- Personalized local Home feed preferences stored privately on your device
- Save searched online playlists directly to your Library, as a Local Playlist, or add tracks to existing playlists and queue
- Ten-band equalizer with AutoEq headphone profiles, Delay, Reverb, 8D Audio, and system equalizer integration
- Four Now Playing styles (Classic, Material 3 Expressive, Apple Music style, and SoundCloud)
- Word-by-word synced lyrics, romanization for 12 languages, shareable lyric & listening receipt cards, and AI lyrics translation
- Home screen widgets (turntable, playlists, and listening insights)
- Crossfade, smart downloads, offline playback support, SponsorBlock, Return YouTube Dislike, and Sleep Timer
- Spotify Canvas & animated album art support
- Android Auto support
- Listen Together shared playback rooms

## Screenshots

<p align="center">
  <img src="asset/screenshot/01.png" width="200" alt="Free and no-ads Home Feed" />
  <img src="asset/screenshot/02.png" width="200" alt="Play everywhere" />
  <img src="asset/screenshot/03.png" width="200" alt="Blur style and Liquid glass" />
  <img src="asset/screenshot/04.png" width="200" alt="Material 3 Expressive" />
  <img src="asset/screenshot/05.png" width="200" alt="Search everything" />

  <img src="asset/screenshot/06.png" width="200" alt="Library" />
  <img src="asset/screenshot/07.png" width="200" alt="Lyrics and Translation" />
  <img src="asset/screenshot/08.png" width="200" alt="Equalizer and AutoEq" />
  <img src="asset/screenshot/09.png" width="200" alt="Personalized feed" />
  <img src="asset/screenshot/10.png" width="200" alt="On-device Analytics" />
</p>

## Building Android (USB Install)

```powershell
# Melodia (Full Debug)
.\gradlew.bat :androidApp:installFullDebug --no-daemon --max-workers=2 "-Dorg.gradle.jvmargs=-Xmx2560m -XX:+UseG1GC" "-Dkotlin.daemon.jvm.options=-Xmx1536m"

# Melodia Lite (Debug)
.\gradlew.bat :androidApp:installLiteDebug --no-daemon --max-workers=2 "-Dorg.gradle.jvmargs=-Xmx2560m -XX:+UseG1GC" "-Dkotlin.daemon.jvm.options=-Xmx1536m"

# Melodia Lite (Release APKs)
.\gradlew.bat :androidApp:assembleLiteRelease --no-daemon --max-workers=2 "-Dorg.gradle.jvmargs=-Xmx2560m -XX:+UseG1GC" "-Dkotlin.daemon.jvm.options=-Xmx1536m"
```

## Architecture

This project follows Clean Architecture and MVVM in UI modules.

<p align="left">
  <img src="asset/dependencies_graph.svg" width="800" />
</p>

## Upstream Guard Check

Do not merge from upstream; run the guard check before every release to verify no upstream links, update channels, or telemetry references have returned:

```powershell
.\tool\check_no_upstream_links.ps1
```

Linux / macOS:
```bash
./tool/check_no_upstream_links.sh
```

See [docs/upstream-inventory.md](docs/upstream-inventory.md) for the full audit and functional-services decision table.

## Legal & License

Licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE) and [legal_disclaimer.md](composeApp/src/commonMain/composeResources/files/legal_disclaimer.md).
Melodia does not host or store copyrighted audio/video files on its servers; all streams originate from public third-party APIs.
