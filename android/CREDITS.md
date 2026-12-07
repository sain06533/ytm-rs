# Credits

## ytm-rs, by grapedjuice

This Android app is a port of **[ytm-rs](https://github.com/grapedjuice/ytm-rs)**, the native
YouTube Music desktop client written in Rust by **grapedjuice** (GPL-3.0-only).

It is a Kotlin re-implementation of ytm-rs's way of talking to YouTube Music, not a
copy of its Rust code or its desktop UI. What it takes from ytm-rs, file by file:

| Here (`app/src/main/java/io/github/ytmrs/android/core/`) | Follows in ytm-rs |
|---|---|
| `YtmApi.kt`: WEB_REMIX request context and headers, visitor ID and client version scraping, consent cookie, radio/"next" request, search filter parameters | `src/ytmapi.rs`, `src/ytm.rs` |
| `Parsers.kt`: how song rows, tiles, shelves, albums, playlists, artists and radio panels are read | `src/ytm.rs` |
| `Streams.kt`: the visionOS and iOS Producer player clients, itag choice (Opus, then AAC), "original audio track" detection for dubbed videos, the HLS fallback | `src/innertube.rs` |
| `Lyrics.kt`: LRCLib lookup, same-song-within-3-seconds rule, synced over plain | `src/lyrics.rs` |

The unit tests reuse ytm-rs's own test vectors for HLS playlists and dubbed audio.

Everything that makes ytm-rs work well is theirs; any bugs in this port are not.
If you like this app, please star and support the original.

## Also

- **yt-dlp**: the player-client definitions ytm-rs (and so this app) mirrors.
- **LRCLib** (https://lrclib.net): synced lyrics.
- **AndroidX Media3, Jetpack Compose, OkHttp, Coil**: the Android building blocks.
- The vector icons are the standard Material Design icons (Apache-2.0).

## License

GPL-3.0-only, same as ytm-rs. See `LICENSE`. If you distribute a build or a fork, you must
keep it under the GPL-3.0 and make the source available.

This project is not affiliated with YouTube or Google.
