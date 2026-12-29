<div align="center">

<h1>Mieru</h1>

**A native Android client for anime, TV shows, and movies.**

[Download](#install) · [Features](#features) · [Build](#build-from-source) · [Docs](#docs) · [License](#license)

</div>

> [!WARNING]
> **Mieru hosts no content.** It ships no media, catalogue, or streams; nothing is hosted,
> re-uploaded, or proxied by this repository or its releases. It is a client for third-party
> services you configure, and those sites, APIs, and providers can change, block, or disappear at
> any time. Point it only at sources you are entitled to use.

Mieru is a native Android client for anime, TV shows, and movies, built with Kotlin, Jetpack Compose,
Material 3, and Media3/ExoPlayer.

- **Three sections plus a library.** Anime reads Miruro-compatible sources; TV and Movies read the
  1waves catalogue; Library and Settings cover saved progress and configuration. Both catalogue
  hosts are configurable in Settings.
- **Browsing.** Anime supports trending, latest, popular, top rated, A-Z, search, and genre filters;
  TV supports trending, search, seasons, and episodes; Movies browses its own catalogue. Episode
  rows carry progress.
- **Progressive source resolution.** Playback starts on the first healthy stream while remaining
  providers and servers keep resolving, appending sources to the player live without reopening it.
- **Fullscreen landscape player.** Play always opens a flat, immersive landscape player with dark
  gradients and Mieru's `#7C5CFF` accent: title and episode context, fixed Info/Prev/Next slots,
  compact 44dp `-10` and `+10` rings in 48dp touch targets around a bare 64dp play/pause control, a
  seek bar with buffered range and skip markers, and a bottom row for Episodes, Speed, Sources (when
  available), Subtitles, Audio, and Quality/Auto. Brightness and volume use left/right swipe
  gestures with a HUD; Back or Info exits in one step.
- **TV episodes and progress.** Progress is stored locally per show, season, and episode. Continue
  Watching follows the latest unfinished episode per show, and the in-player Episodes sheet jumps
  between seasons and episodes without leaving the player.
- **Local and account-free.** Resume positions, continue watching, watchlist, and share links are
  stored on device. No account is required.
- **In-app updates.** Checks GitHub releases and installs `app-release.apk` through the Android
  package installer.

## Install

Download `app-release.apk` from the [latest release](https://github.com/soulsam480/mieru/releases/latest),
then install it:

```bash
adb install -r app-release.apk
```

Or sideload the APK on the phone and allow "install unknown apps". Mieru requires Android 8.0 or
newer (`minSdk 26`).

In-app updates check GitHub and install new releases in place from the Updates setting.

## Features

### Sources and provider resolution

Mieru resolves sources progressively across providers and their inner servers. Direct HTTP resolvers
handle Vidrock, Vidy, and Vidzee; providers without a direct API (Vidfast, Vidlink, viduki) resolve
through an offscreen WebView that is destroyed once the playlist URL is captured. Vidlink also has a
direct DASH/HEVC path.

A bounded first-segment HLS check filters dead placeholder sources before playback. The Quality
sheet exposes all real ExoPlayer video renditions plus the current source's URL or master qualities
(including Vidy playlists and discrete qualities), with one Auto row for adaptive/master playback,
bitrate fallback labels, and deduplicated, sorted options. A single real quality is shown honestly
without a duplicate Auto row, and re-picking the current quality leaves playback unchanged.

Failed providers stay visible in the source list as `Unavailable` or `No working source` instead of
being dropped. When playback fails, Mieru falls back across remaining options with a loop guard,
demotes dead cached sources, restores position and tracks, and offers Retry, Choose source, and Back
on the error overlay.

### Player and subtitles

Playback always opens in immersive landscape with no portrait layout and no fullscreen toggle; Back
or Info exits in one step. The flat chrome uses dark top and bottom gradients, a top-left Back
button, title/episode context, fixed `Info | Prev | Next` slots, and compact 44dp `-10` and `+10`
rings in 48dp touch targets around a bare 64dp play/pause control. A thin 1dp seek bar shows the
buffered range, intro/outro skip markers, a scrub tooltip, and elapsed/remaining time.

The bottom action row opens dark sheets for Episodes, Speed, Sources (when available), Subtitles, Audio, and
Quality/Auto. The Episodes sheet is available for TV and Anime: TV offers season chips with
on-demand loading and retry, and newest-first rows with thumbnails, episode numbers, titles, dates,
runtimes, progress bars, and a current marker; Anime lists the current show's episodes newest-first,
hides placeholders, and dims unreleased rows with their air dates. Selecting an episode switches in
place while preserving source preference and progress, and finished episodes restart at zero. The Up
Next countdown is held while the picker is open and restarts on close without a selection; the sheet
is hidden for movies.

Audio honors the Sub/Dub preference in Settings. Subtitle tracks have size, color, background, and
outline styling. Controls include double-tap ±10 s seek, left/right swipe gestures for brightness
and volume with an on-screen HUD (no left brightness rail), hold-to-boost, a skip intro/outro pill
with optional auto-skip, TV Prev/Next navigation, an up-next countdown, and MediaSession controls.
Flat overlays cover Up Next, skip/notice states, loading, and errors.

Subtitles include embedded and side-loaded tracks plus OpenSubtitles through the keyless public
Stremio addon (`opensubtitles-v3.strem.io`). Tracks are ranked per language, rejecting invalid,
hearing-impaired, and split-release files; the preferred language comes from the device locale with
English as fallback; labels use clean language names; cached playback refreshes subtitles in the
background.

Playback pauses when the app goes to the background. There is no background playback, downloads, or
offline mode.

### Library, settings, and updates

Resume positions per episode and movie, continue watching, watchlist, and share links are stored
locally; no account is required. TV progress is tracked per show, season, and episode: Continue
Watching shows the latest unfinished episode per show, stays visible when one episode finishes while
others remain, and promotes an episode as soon as it opens or auto-plays next. Prev and earlier
seasons let you move backwards; TV detail shows episode progress bars, resumes saved positions, and
the TV tab refreshes on return. Unknown-duration streams still save progress. All progress remains
device-local. Settings edit Miruro-compatible source URLs (default `https://www.miruro.cx`), the
1waves site URL (default `https://www.1waves.gd`), Sub/Dub preference, auto-skip, and updates. The
source list can be tested, added to, removed, and reset from Settings.

Updates check GitHub's latest release, download `app-release.apk`, and install it through the
Android package installer. New versions use the same release signer and keep local data.

## Build from source

The toolchain is managed with [mise](https://mise.jdx.dev); Android Studio is not required.

```bash
mise use -g java@21.0.13+9.0.LTS gradle@9.7.0 android-sdk@latest
export ANDROID_HOME="$(mise where android-sdk)"
"$ANDROID_HOME/cmdline-tools/23.0/bin/sdkmanager" --licenses
"$ANDROID_HOME/cmdline-tools/23.0/bin/sdkmanager" --install "platform-tools" "platforms;android-37.0" "build-tools;37.0.0"
export JAVA_HOME="$(mise where java)"
cd app && gradle :app:assembleDebug
# debug APK: app/app/build/outputs/apk/debug/app-debug.apk (from repo root)
```

Run JVM unit tests with `cd app && gradle :app:testDebugUnitTest`. Some tests hit live providers and
need network. Check formatting with `cd app && gradle :app:spotlessCheck` (use `spotlessApply` to
fix). Release signing uses a local keystore.

## Docs

| Document | Contents |
|---|---|
| [Design](docs/specs/2026-11-13-miruro-native-android-design.md) | Architecture and API decisions |
| [Plan](docs/plans/2026-11-13-miruro-native-android-plan.md) | Task-by-task implementation plan |
| [TV and movies design](.opencode/specs/2026-11-19-tv-movies-design.md) | Catalogue and provider design for TV and movies |
| [Streaming API notes](skills/reverse-engineering-streaming-apis/SKILL.md) | Provider constraints and reverse-engineering notes |

## License

**AGPL-3.0-or-later**. See [`LICENSE`](LICENSE).

Features and design decisions were inspired by Mangayomi (Apache-2.0, by the Mangayomi contributors),
including interchangeable sources, intro/outro skipping, and player affordances such as speed,
up-next, and hold-to-boost. Mieru contains no Mangayomi source code; the attribution is in
[`NOTICE`](NOTICE).
