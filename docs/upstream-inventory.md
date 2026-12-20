# Upstream Inventory & Decoupling Audit

Generated on branch `remove-upstream-links` (Preflight baseline: `:androidApp:assembleDebug` PASSED; `:composeApp:jvmTest` 118 tests, 116 passed, 2 pre-existing `SimpIconsFitTest` failures).

## 1. Starting State

- **App `applicationId`**: `com.maxrave.simpmusic` (`lite` suffix: `.lite`, `debug` suffix: `.dev`) — **UNCHANGED** (see warning in final report).
- **`versionName`**: `2.8.0` | **`versionCode`**: `65`
- **`.gitmodules`**: `submodule "core"` -> `https://github.com/Mudassir-dev12/core.git`
- **Remotes (before)**:
  - Root: `origin` (`https://github.com/Mudassir-dev12/melodia.git`), `upstream` (`https://github.com/maxrave-dev/SimpMusic.git`)
  - `core/`: `origin` (`https://github.com/Mudassir-dev12/core.git`)

## 2. Inventory by Category

| File & Line | Match / Pattern | Category | Decision |
|---|---|---|---|
| `core/service/kotlinYtmusicScraper/.../Ytmusic.kt:733,738,744` | `api.github.com/repos/maxrave-dev/SimpMusic/releases/latest`, `f-droid.org/.../com.maxrave.simpmusic` | Update check | **Remove / Replace** (4.1) |
| `core/data/.../repository/UpdateRepositoryImpl.kt:50` | `github.com/maxrave-dev/SimpMusic/blob/dev/fastlane/...` | Release notes fetch | **Remove / Replace** (4.1) |
| `composeApp/.../App.kt:497,983-1015` | `shouldShowUpdateDialog`, `openUrl("https://simpmusic.org/download")` | Update dialog | **Replace** with Melodia updater (4.1) |
| `core/service/kotlinYtmusicScraper/.../Ytmusic.kt:1468,1472` | `raw.githubusercontent.com/maxrave-dev/simpmusic-files/.../remote-config*.json` | Upstream remote config | **Remove** (4.4) |
| `androidApp/.../service/rss/RssFeedNotifyWork.kt:176-179` | `https://www.simpmusic.org/rss.xml`, `https://maxrave.dev/articles/` | Upstream blog/notices | **Remove** (4.4) |
| `composeApp/src/iosMain/.../IosBackgroundWork.kt:87-88` | `https://www.simpmusic.org/rss.xml`, `https://maxrave.dev/articles/` | Upstream blog/notices | **Remove** (4.4) |
| `composeApp/.../ui/component/BlogPromoDialog.kt:41` | `https://www.simpmusic.org/blogs` | Promotional link/dialog | **Remove** (4.2) |
| `composeApp/.../ui/component/FootgunsStarDialog.kt:36,40` | `github.com/maxrave-dev/kotlin-footguns` | Promotional link/dialog | **Remove** (4.2) |
| `composeApp/.../ui/component/ReviewDialog.kt:46,80-115` | `github.com/maxrave-dev/SimpMusic`, `producthunt.com`, `buymeacoffee.com/maxrave`, `x.com/maxrave_dev` | Promotional / donate dialog | **Remove** (4.2) |
| `composeApp/.../ui/screen/other/UnofficialBuildScreen.kt:52` | `https://simpmusic.org/download` | Upstream download link | **Remove / Replace** (4.2) |
| `composeApp/src/jvmMain/.../Cookies.jvm.kt:66,102` | `simpmusic.org/blogs/...` | Upstream help/blog link | **Remove** (4.2) |
| `composeApp/.../ui/screen/home/SettingScreen.kt` & `SettingsViewModel.kt` | Upstream About/donate/GitHub/update/Sentry links | Links & About | **Replace** via `MelodiaLinks.kt` (4.2, 4.6) |
| `core/service/kotlinYtmusicScraper/.../models/YTItem.kt:51,81,98,116,132` | `https://simpmusic.org/app/...` | Share links | **Replace** with `https://music.youtube.com/...` (4.2) |
| `core/service/discord/.../DiscordRpc.kt:71-72,140` & `kizzy/.../DiscordRPC.kt:37-38,52` | `Listen on SimpMusic`, `simpmusic.org`, `maxrave-dev/SimpMusic`, `api.simpmusic.org/.../logo.png` | Branding & links | **Replace** with Melodia / remove upstream links (4.2, 4.3) |
| `androidApp/src/main/AndroidManifest.xml:162-172` | `<data android:host="simpmusic.org" />` | Upstream web deep link | **Remove**; keep `simpmusic://` custom scheme (4.2) |
| `androidApp/build.gradle.kts`, `composeApp/build.gradle.kts`, `crashlytics/`, `.github/workflows/*.yml` | Sentry Gradle plugin, `SENTRY_DSN`, `org.set("simpmusic")`, `configCrashlytics` | Upstream telemetry / crashlytics | **Remove / Disable** (4.4) |
| `composeApp/src/commonMain/composeResources/values*/*.xml` (186 hits) | `SimpMusic` in locale strings | User-visible branding | **Replace** with `Melodia` (4.3) |
| `git remote upstream` | `https://github.com/maxrave-dev/SimpMusic.git` | Upstream git remote | **Remove** (`git remote remove upstream`) (4.5) |
| `settings.gradle.kts`, `gradle/libs.versions.toml` | `jitpack.io`, dependency coordinates | Dependency pinning | **Pin & lock** (4.5) |
| `LICENSE`, source file headers, `aboutlibraries.json`, `legal_disclaimer.md` | GPL-3.0 / copyright notices | Legal notices | **Keep** (4.6) |
| `package com.maxrave...`, `import com.maxrave...` | Internal Kotlin packages | Internal package IDs | **Keep** |

## 3. Owner Decision Table — Functional Upstream-Hosted Services (Kept)

| Host | Feature Using It | Impact if Blocked | Data Sent | Options |
|---|---|---|---|---|
| `api-lyrics.simpmusic.org` | Synced lyrics lookup & user-contributed lyrics (`SimpMusicLyrics.kt`) | Community synced lyrics stop loading (other lyrics providers still work) | Track title, artist, duration, videoId | Keep / Replace with another lyrics API / Self-host later |
| `chart.simpmusic.org` | Melodia Charts playlists (`Ytmusic.kt:474`, `GridLibraryPlaylist.kt`, `SearchScreen.kt`) | Community charts section becomes empty | Country code, HTTP User-Agent | Keep / Replace with YouTube Music charts / Self-host later |
| `raw.githubusercontent.com/maxrave-dev/simpmusic-files/main/registry/player_configs.json` | YouTube stream cipher decryption config (`FaradayCipherEngine.kt`) | Some YouTube stream signature deciphering may fall back or fail | None (static JSON GET) | Keep / Mirror JSON to Melodia repo |
| `github.com/maxrave-dev/simpmusic-files/releases/download/abc/kuromoji-ipadic-0.9.0-dict.tar.gz` | On-demand Japanese lyrics romanization dictionary (`KuromojiDictionary.kt`) | Japanese romanization dictionary download fails | None (static archive GET) | Keep / Mirror archive to Melodia repo |

## 4. Guard Check

Run before every release (and do not merge from upstream):
- Windows: `.\tool\check_no_upstream_links.ps1`
- Linux/macOS: `./tool/check_no_upstream_links.sh`

Both scripts scan tracked files in the app repository and `core/` against `tool/upstream_allowlist.txt`.
