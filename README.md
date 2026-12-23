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
- **Player and subtitles.** ExoPlayer playback with quality choices, Sub/Dub audio preference,
  gesture controls, intro/outro skip, up-next countdown, and embedded or OpenSubtitles tracks.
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
sheet offers Auto, per-server resolutions, and HLS master-playlist variants.

Failed providers stay visible in the source list as `Unavailable` or `No working source` instead of
being dropped. When playback fails, Mieru falls back across remaining options with a loop guard,
demotes dead cached sources, restores position and tracks, and offers Retry, Choose source, and Back
on the error overlay.

### Player and subtitles

The player exposes Source, CC, Audio, Quality, and Speed sheets; Audio honors the Sub/Dub preference
in Settings. Subtitle tracks have size, color, background, and outline styling. Controls include
double-tap ±10 s seek, brightness and volume drag gestures, hold-to-boost, a skip intro/outro pill
with optional auto-skip, an up-next countdown, and MediaSession controls.

Subtitles include embedded and side-loaded tracks plus OpenSubtitles through the keyless public
Stremio addon (`opensubtitles-v3.strem.io`). Tracks are ranked per language, rejecting invalid,
hearing-impaired, and split-release files; the preferred language comes from the device locale with
English as fallback; labels use clean language names; cached playback refreshes subtitles in the
background.

Playback pauses when the app goes to the background. There is no background playback, downloads, or
offline mode.

### Library, settings, and updates

Resume positions per episode and movie, continue watching, watchlist, and share links are stored
locally; no account is required. Settings edit Miruro-compatible source URLs (default
`https://www.miruro.cx`) and the 1waves site URL (default `https://www.1waves.gd`), along with
Sub/Dub preference, auto-skip, and updates. The source list can be tested, added to, removed, and
reset from Settings.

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
