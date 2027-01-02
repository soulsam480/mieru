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
Material 3, and Media3/ExoPlayer. The UI follows the Slate design with Manrope typography and a
System / Light / Dark theme setting in Settings → APPEARANCE (default System). Dark uses `#0C1218`
background, `#131C24` surface, and `#8FB9B2` accent; light uses `#EEF3F5` background, `#F8FBFC`
surface, and `#1E6E66` accent. The player is always dark.

- **Three sections plus a library.** Anime reads Miruro-compatible sources; TV and Movies read the
  1waves catalogue; Library and Settings cover saved progress and configuration. Both catalogue
  hosts are configurable in Settings. The top bar shows the section name (`Anime` / `TV` / `Movies`,
  `Mieru` on Search) with Library (bookmark) and Settings (gear) icons; Search adds a Back arrow
  beside `Mieru` that returns to the section it came from, and tapping that section's bottom tab
  does the same. The bottom bar has three tabs: Anime / TV / Movies. Section switches and the
  player crossfade; pushed pages use a short slide, and predictive back follows the same motion
  instead of shrinking the screen toward the centre.
- **Browsing.** Anime, TV, and Movies have a search field opening the Search screen with an
  icon-only `Genres` button (sliders icon) at its right end opening a bottom sheet (All, Action,
  Adventure, Comedy, Drama, Fantasy, Mystery, Romance, Sci-Fi, Slice of Life, Sports; TV and Movies
  omit `Slice of Life` and `Sports`, which have no TMDB match; multi-select, Clear / Show results).
  All three screens have sort tabs Latest, Trending, Popular, Top rated, A–Z and load more pages as
  the grid scrolls. TV and Movies add a leading `For you` tab when that section has watch history
  (then selected by default instead of Latest), paging 1waves/TMDB recommendations from up to three
  recent titles with watched titles excluded; selecting `For you` clears the genre filter, and
  applying genres switches to Latest. TV and Movies filter genres server-side. A vertical 3-column
  poster grid shows titles, with a header naming the selected genres joined with `·` only when a
  genre filter is active. Search queries anime and TV/movie catalogs together with All / Anime / TV
  / Movies filter chips and result rows; Back returns to where you came from.
- **Progressive source resolution.** Playback starts on the first healthy stream while remaining
  providers and servers keep resolving, appending sources to the player live without reopening it.
- **Fullscreen landscape player.** Play always opens a flat, immersive, always-dark landscape player
  with `#8FB9B2` accent: a top row with Back, title + episode caption, and `Details`; a centre `-10`
  ring, play/pause, and `+10` ring; a seek bar with elapsed/remaining time, buffered range, and skip
  markers; and a bottom row with `Episodes`, `Speed <x>`, `Sources` (when available), `Subtitles`,
  `Audio`, `Quality <auto/label>`, then `Prev`, `Next`, and an icon-only fill-screen toggle. Bottom
  sheets cover Sources, Quality, Subtitles (plus Subtitle style: Size, Colour, Background, Outline),
  Audio, Speed, and Episodes (season chips + episode rows). Brightness and volume use left/right swipe gestures with a HUD;
  Back or Details leaves the player in one step.
- **Detail and Library.** Detail pages have a 200dp hero with Back, bookmark, and share; a title and
  meta line; a primary action pill (`Continue EP n` when resuming, otherwise `Watch EP n`, or
  `Play movie` for movies) with bookmark and share buttons; and `Episodes / About` tabs for anime
  and TV with season chips, an episode count,
  and a vertical episode list (16:9 thumbnail falling back to the show's cover art when the episode
  has none, number badge, title, date/runtime/percent, progress bar, play marker on the current
  episode). Movie detail shows the synopsis and a facts row (year, runtime, `Sub · Dub`). Library has
  continue watching rows and a 3-column watchlist grid with a
  bookmark toggle on each card that removes it.
- **TV episodes and progress.** Progress is stored locally per show, season, and episode. Continue
  Watching follows the latest unfinished episode per show, and the in-player Episodes sheet jumps
  between seasons and episodes without leaving the player.
- **Local and account-free.** Resume positions, continue watching, watchlist, and share links are
  stored on device. No account is required.
- **In-app updates.** When a newer GitHub release is known, a dismissible bar above the bottom bar
  offers `Update <version> available` with the download size and an `Update` button that downloads
  `app-release.apk` and opens the Android package installer.

## Install

Download `app-release.apk` from the [latest release](https://github.com/soulsam480/mieru/releases/latest),
then install it:

```bash
adb install -r app-release.apk
```

Or sideload the APK on the phone and allow "install unknown apps". Mieru requires Android 8.0 or
newer (`minSdk 26`).

In-app updates show a bar on the main screens, or can be checked manually in Settings → UPDATES.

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

Playback always opens in immersive landscape with no portrait layout; Back or Details leaves the
player in one step. The always-dark flat chrome uses top and bottom gradient scrims. The top row
holds Back, title and episode caption, and `Details`; the centre has 44dp `-10` and `+10` rings in
48dp touch targets around a bare 64dp play/pause control. A thin 1dp seek bar shows
elapsed/remaining time, the buffered range, intro/outro skip markers, and a scrub tooltip. The
bottom row holds `Episodes`, `Speed <x>`, `Sources` (when available), `Subtitles`, `Audio`, and
`Quality <auto/label>`, followed by `Prev`, `Next`, and an icon-only fill-screen button right of
`Next` that toggles between fit (letterboxed) and zoom-to-fill cropping.

The bottom action row opens dark sheets for Episodes, Speed, Sources, Subtitles (with `Subtitle
style`: Size, Colour, Background, Outline), Audio, and Quality. The Episodes sheet is available for
TV and Anime: TV offers season chips with on-demand loading and retry, and newest-first rows with
thumbnails, episode numbers, titles, dates, runtimes, progress bars, and a current marker; Anime
lists the current show's episodes newest-first, hides placeholders, and dims unreleased rows with
their air dates. Selecting an episode switches in place while preserving source preference and
progress, and finished episodes restart at zero. The Up Next countdown is held while the picker is
open and restarts on close without a selection; the sheet is hidden for movies.

Audio honors the Sub/Dub preference in Settings. Subtitle tracks have size, colour, background, and
outline styling. Controls include double-tap ±10 s seek, left/right swipe gestures for brightness
and volume with an on-screen HUD (no left brightness rail), hold-to-boost, a skip intro/outro pill
with optional auto-skip, TV Prev/Next navigation, an up-next countdown, and MediaSession controls.
Pinch out on the video zooms to fill the screen; pinch in returns to normal fit. Flat overlays cover
Up Next, skip/notice states, loading, and errors.

Subtitles include embedded and side-loaded tracks plus OpenSubtitles through the keyless public
Stremio addon (`opensubtitles-v3.strem.io`). Tracks are ranked per language, rejecting invalid,
hearing-impaired, and split-release files; the preferred language comes from the device locale with
English as fallback; labels use clean language names; cached playback refreshes subtitles in the
background. The `Search OpenSubtitles` row in the Subtitles sheet is disabled with `Not available
yet`.

Playback pauses when the app goes to the background. There is no background playback, downloads, or
offline mode.

### Library, settings, and updates

Resume positions per episode and movie, continue watching, watchlist, and share links are stored
locally; no account is required. TV progress is tracked per show, season, and episode: Continue
Watching shows the latest unfinished episode per show, stays visible when one episode finishes while
others remain, and promotes an episode as soon as it opens or auto-plays next. Prev and earlier
seasons let you move backwards; TV detail shows episode progress bars, resumes saved positions, and
the TV tab refreshes on return. Unknown-duration streams still save progress. All progress remains
device-local. Settings has seven sections: `SOURCES` (radio-select the active source, `Active` pill,
delete non-active sources, `Test` / `Reset`; default `https://www.miruro.cx`), `ADD A SOURCE`
(`Name (optional)`, `Base URL`, `Add`), `1WAVES · TV & MOVIES` (site URL, default
`https://www.1waves.gd`, `Save` / `Reset`), `PLAYBACK` (`Sub` / `Dub` segmented control,
`Auto-skip intro & outro` switch), `APPEARANCE` (`System` / `Light` / `Dark`), `UPDATES`
(`Installed <version>`, `Check`, and `Download & install` when an update is available), and
`SHARE MIERU` (`Share`, opening the Android share sheet with the latest release link
`https://github.com/soulsam480/mieru/releases/latest`).

Updates check GitHub's latest release and show a Slate-styled bar above the bottom bar on browse,
Search, Library, and detail screens (hidden in Settings and the player) with `Update <version>
available`, the download size, and an `Update` button that downloads `app-release.apk` and opens
the Android package installer. Downloading shows `Downloading…` with a progress indicator and
failures offer `Retry`; X dismisses that version until a newer release. Settings → UPDATES still
offers `Check` and `Download & install`. New versions use the same release signer and keep local
data.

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
