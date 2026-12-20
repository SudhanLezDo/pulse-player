# Pulse Player
Android TV / Google TV / phone video player (Kotlin, Compose), package `com.pulseplayer.app`.

- `Engine.kt`: `ExoEngine` (TV's video chip, default) and `MpvEngine` (automatic fallback when the chip cannot decode a track or open the file).
- `PlayerActivity.kt`: playback state, picture size (`changeZoom`, `place`), live seeking (`scrubTo` / `endScrub`), 0-200% volume, remote keys.
- Two interfaces, never one layout for both: `PhonePlayer.kt` + `PhoneHome.kt` (touch), `TvPlayer.kt` + `TvHome.kt` (remote). `isTv()` picks one.
- `Motion.kt`: the one motion language (Material 3 Expressive springs): `press`, `arrive`, `pop`, `SwapIcon`, `Rolling`, `Morph`, `Motion.pages`. Every new control must use these, never fixed durations or plain `clickable`.
- `Look.kt`: colours, frosted glass (`Modifier.pane`; `PageFrost` blurs Compose pages, `VideoFrost` stretches a tiny PixelCopy of the video), seek preview frames, thumbnails.
- `MainActivity.kt`: permission and start. `Data.kt`: settings, resume, zoom memory, fonts, file browsing. `Update.kt`: in-app update.
- User's rules: the picture always stays centred (no panning); no engine names such as ExoPlayer or mpv in the interface (credits only); small, simple controls; transparent navigation bar; plain black or white background by theme, no gradients; settings without explanatory second lines; the player's seek bar stands alone, not in one panel with the buttons; speed lives in More.
- `OnlineSubs.kt`: keyless subtitle search: title via Stremio's Cinemeta, subtitles via its OpenSubtitles v3 add-on (community service, can change). Saves `<video>.<lang>.srt` beside the video; falls back to app storage when the folder is read-only.
- `FilmInfo.kt`: IMDb rating, year, story and episode names from Cinemeta (free, no key), cached a month, switch in the settings. IMDb's own API is paid.
- Picture size: the whole picture is the default everywhere; the phone player has a Picture size button and no zoom button (pinch).
- `VideoFiles.kt`: rename / share / delete after holding a video (`VideoMenu` in `PhoneHome.kt`); subtitles and everything remembered about the video move along.
- `Sheet` in `PhoneHome.kt` is the only popup: full-size window, only the card moves. Never animate the size of a dialog window, and close it with the function its content receives.
- On phones the subtitle never moves when the controls show (normal height 12 %, just above the seek bar); only the TV lifts it.
- Next / previous on phones: `PlayerActivity.Turn` + `PageTurn` in `PhonePlayer.kt` (copy of the last frame slides out, the next thumbnail slides in, then melts into the video). mpv draws on a full-screen surface, so its copy is the whole screen (`surfaceIsPicture`).
- Watch page: Series and Movies in rows (`seriesRows`, `movieRows`; 0 = swipe, 9 = all), a tap on the name opens `ShelfPage`; All videos is folded (`allOpen`) when there are series or movies.
- Volume swipe: stops at 100 %; only a new swipe starting there reaches 200 %.
- Holding a subtitle selects it (`PlayerActivity.editing`): drag = height, pinch = size, tap elsewhere = back to the video. Holding elsewhere = double speed.
- Background play, sound only and Android Auto were removed in 0.3.6 at the user's request (they are in the GitHub history at 0.3.5). Leaving the player pauses it. Never show video in a moving car, not even for a test.
- `Buttons.kt`: places of the phone player's buttons (`Layout`) and the drag and drop editor in the settings. New player buttons go into `Control`.
- Sliders and the seek bar move only when the handle is grabbed (`Modifier.grabHandle`); never react to a touch elsewhere on the track.
- Questions in dialogs are one short line, without explanations.
- Zoom: 100% = size given by the picture shape; 25-400% in 1% steps, centred; saved per video or per folder.
- Never add another FFmpeg-based library (e.g. nextlib): its `libavcodec.so` clashes with libmpv's. libmpv binaries are GPL-3.0: sharing the app publicly means sharing its source.
- Test hardware: TCL 65Q6C (MT9653, Android 14, runs 32-bit apps only) and Vu TV (MT9632, Android 11, 32-bit, 2 GB RAM; the weaker one).
- Build `./build-apk.sh`, release `./release.sh "<notes>"`. Signing key `pulseplayer-signing.p12` + Keychain item "PulsePlayer signing key". Never replace the key: installed apps could no longer update.
