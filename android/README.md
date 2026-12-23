# ytm-android

An unofficial, open-source **YouTube Music player for Android**, ported from
[ytm-rs](https://github.com/grapedjuice/ytm-rs) by grapedjuice. See [CREDITS.md](CREDITS.md).

Native Kotlin + Jetpack Compose, with Media3 for playback. Built for **Android 16 (API 36)**
and follows Android 15's rules (foreground-service types, edge-to-edge). Runs on Android 8.0+.

## What works (v0.3)

- Home feed, search (songs, albums, artists, playlists, videos), album / playlist / artist pages
- Background playback with a media notification, lock-screen and Bluetooth controls; a song's radio
  follows it; queue, shuffle, repeat, play next / add to queue
- Synced lyrics (LRCLib); tap a line to jump to it
- **Sign in with Google**: personalised Home, your **Library** (playlists, albums, artists, liked
  songs), like songs, add songs to playlists, create playlists, save albums and playlists
- **Import playlists from other apps**: a public Spotify link, a CSV export (Exportify, TuneMyMusic
  and similar), a text file or a pasted "Artist - Title" list. Each song is matched on YouTube Music
  with ytm-rs's matching rules, and you review the matches before the playlist is created
- **Paste a link** into search: YouTube and YouTube Music songs, albums, artists and playlists, and
  songs and albums from Spotify, Apple Music, Shazam and TikTok (found on YouTube Music by title,
  artists and length). A Spotify playlist link opens the import
- **Search suggestions** as you type
- **Better lyrics**: Aeri's lyrics service (several providers) with LRCLib as the fallback
- **Sign in by pasting cookies** if Google won't sign you in inside the app
- **Export a playlist** as CSV or JSON, with its total play time in the header
- **Sleep timer** (15 to 60 minutes, or at the end of the song) and **Song info** (codec, bitrate) in the
  player's menu
- **Speed dial** on Home in YouTube Music's newer layout; artist folders for downloaded albums
- **Downloads into a folder you choose** (Android's folder picker): single songs, whole albums,
  playlists or liked songs, with a progress notification. Downloaded songs play from the file,
  with no data use

## From the desktop app, not here

Aeri's other new desktop features aren't ported: themes, the mini player and tray, keyboard shortcuts,
Listen together / Jam, Sing mode, word-by-word lyrics and translations, extra audio sources and
FLAC, MP3 conversion, crossfade, history and stats. Some don't fit a phone; the rest are candidates.

## What isn't there yet

Downloads have no embedded tags or cover art yet (files are named "Artist - Title.m4a"), there is
no podcast or music-video support, equalizer, scrobbling or Cast, and a full-length Spotify import
needs a CSV (Spotify's public page shows only 100 songs).

## How sign-in works

A sign-in page from Google opens inside the app. You type your password into Google's page, not
the app. Once you're in, the app reads the session cookies Google set (the same ones a browser tab
keeps), checks them against youtube.com, and stores them **encrypted with a key in the Android
Keystore**. Requests are then signed the way youtube.com signs its own (SAPISIDHASH), and the app
refreshes the session's short-lived cookies as a browser tab does. Sign out in Settings removes it.

Google sometimes refuses sign-in inside an embedded browser ("This browser or app may not be
secure"). The page identifies itself as Chrome to avoid that, but if Google blocks it for your
account, please open an issue: the next step would be a cookie-import fallback.

## Downloads

Pick a folder once in Settings (Android only gives the app that one folder). Songs are fetched in
ranged pieces and saved as `.m4a` (AAC), or `.webm` if no AAC stream exists. "Folder per album or
playlist" puts an album's songs in a folder named after it. Removing a download deletes its file.
Only download what you have the right to.

## Get an APK (no Android Studio needed)

1. Fork the repository and push this `android/` folder and `.github/workflows/android.yml`.
2. On GitHub: **Actions → Android → Run workflow**. When it finishes, download the
   **ytm-android-apk** artifact, unzip, and install the `.apk` on your phone
   (allow "install unknown apps" for your browser/file manager).
3. To publish a download page instead: `git tag v0.1.0 && git push --tags`. The APK is attached to
   a GitHub Release.

## Build it yourself

You need **JDK 17** and the **Android SDK** (Platform 36). Easiest: open `android/` in Android
Studio and press Run. From a terminal:

```sh
cd android
./gradlew assembleRelease        # APK in app/build/outputs/apk/release/
./gradlew testDebugUnitTest      # runs the parser / stream / lyrics tests
```

Without your own key the release APK is signed with the local debug key, so it installs but
isn't suitable for a store. To sign with your own, set `YTM_KEYSTORE_FILE`, `YTM_KEYSTORE_PASSWORD`,
`YTM_KEY_ALIAS`, `YTM_KEY_PASSWORD` (in CI: the secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`).

Want Android 15+ only? In `app/build.gradle.kts` set `minSdk = 35`.

## Make it yours

- Change the package/app id (`io.github.ytmrs.android`) and the project URL in
  `YtmApplication.kt` (sent to LRCLib as the app's identity).
- Keep `CREDITS.md`, `LICENSE` and the About screen's credits; the GPL requires you to keep the
  license and source available.

## How it is put together

```
app/src/main/java/io/github/ytmrs/android/
  core/       pure Kotlin, no Android (unit-tested): YouTube Music API, session & request signing,
              parsers, stream lookup, lyrics, song matcher, playlist importers, chunked downloader
  playback/   PlaybackService (Media3 ExoPlayer + MediaSession) and PlayerController (UI side)
  downloads/  DownloadManager, DownloadService (foreground service), DownloadStore
  data/       Settings, SessionVault (Keystore-encrypted session)
  ui/         Compose screens
  AppViewModel.kt, MainActivity.kt, YtmApplication.kt
```

A queued song's URI is `ytm://audio/<videoId>`. The real stream URL is looked up only when the
player opens it (a Media3 `ResolvingDataSource`), so stale URLs aren't a problem; if a song
fails it re-resolves, then tries the HLS stream, then skips to the next.

## Keeping it working

YouTube changes its private API now and then. The stream client definitions in `core/Streams.kt`
(client name/version, user agents) mirror ytm-rs's `src/innertube.rs` and yt-dlp's; when playback
breaks, check what upstream changed and update them together. Parsing lives in `core/Parsers.kt`.

## Status and honesty

The `core` package is compiled and tested (74 tests, including ytm-rs's own test cases for the
song matcher, HLS and dubbed audio) but has **not been run against live YouTube or Spotify
responses**. The Android layer (Compose screens, services, the sign-in WebView, the folder picker)
is written against the documented APIs and only gets its real test on your device and in CI.
The riskiest parts are Google sign-in inside the WebView, the Spotify embed-page reader (it
reads a page Spotify may change), and downloads into every kind of folder provider. If something
fails, open an issue with what you saw (and the log if it's a build).

## Legal

Not affiliated with YouTube or Google. It uses YouTube Music's non-public web API; use it in
line with YouTube's Terms of Service. GPL-3.0-only.
