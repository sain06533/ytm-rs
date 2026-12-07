# ytm-android

An unofficial, open-source **YouTube Music player for Android**, ported from
[ytm-rs](https://github.com/grapedjuice/ytm-rs) by grapedjuice. See [CREDITS.md](CREDITS.md).

Native Kotlin + Jetpack Compose, with Media3 for playback. Built for **Android 16 (API 36)**
and follows Android 15's rules (foreground-service types, edge-to-edge). Runs on Android 8.0+.

## What works (v0.1)

- Home feed, search (songs, albums, artists, playlists, videos), album / playlist / artist pages
- Playback in the background with a media notification, lock-screen and Bluetooth controls
- Play a song and its radio follows it; queue view, shuffle, repeat
- Synced lyrics (LRCLib), tap a line to jump to it
- Falls back to YouTube's HLS stream when a plain stream gets cut off

## What isn't there yet

Sign-in (so no Library, likes, or personalised Home), downloads / offline, podcasts, music videos,
equalizer, scrobbling, Cast. ytm-rs has all of these on desktop; they're good next steps.
Sign-in would be a WebView that captures Google's cookies, like ytm-rs does on desktop.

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
  core/       pure Kotlin, no Android: YouTube Music API, parsers, stream lookup, lyrics (unit-tested)
  playback/   PlaybackService (Media3 ExoPlayer + MediaSession) and PlayerController (UI side)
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

The `core` package is compiled and tested (19 tests, including ytm-rs's own test vectors) but has
**not been run against live YouTube responses**. The Android/Compose layer was written without an
Android toolchain at hand and its first real build is yours: if the CI build fails or
something looks off on a device, please open an issue with the log.

## Legal

Not affiliated with YouTube or Google. It uses YouTube Music's non-public web API; use it in
line with YouTube's Terms of Service. GPL-3.0-only.
