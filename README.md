# Pulse Player

A video player for Android phones, Android TV and Google TV, with zoom to an exact percentage.

**Download:** https://pulseapps-nu.vercel.app/player (Android 8.0 or newer). This is an early version.

## Features

- Zoom from 25% to 400% in 1% steps, always centred, by pinching or with the TV remote. Remembered per video or per folder.
- Two interfaces: touch gestures on phones, arrows and OK on TVs.
- Live picture and preview frames while seeking.
- Resume, next video in the folder, speed, sound up to 200%.
- Subtitle size, font, colour, edge, background, position and timing. Online search on OpenSubtitles.com.
- Uses the device's video chip first, and mpv for files the chip cannot play.

## Build

You need JDK 17 or newer and the Android SDK (platform 37.1).

```bash
keytool -genkeypair -alias pulseplayer -keyalg RSA -keysize 3072 -validity 36500 \
  -storetype PKCS12 -keystore pulseplayer-signing.p12
PULSE_KS_PASS='your key password' ./gradlew assembleRelease
```

An app signed with your own key cannot update one signed with ours. For the online subtitle search, put an
[OpenSubtitles.com](https://www.opensubtitles.com) API key in `opensubtitles-key.txt`.

`vercel-update/address.txt` is the address the app checks for updates. Empty it in your own version.

## Licence

Pulse Player is free software under the [GNU General Public License 3.0](LICENSE).

| Part | Licence |
| --- | --- |
| [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android) 1.1.0 (mpv, FFmpeg and others, unmodified; source and build scripts there) | GPL-3.0-or-later |
| AndroidX, Media3, Jetpack Compose | Apache-2.0 |
| Material Symbols | Apache-2.0 |
| Fonts in `assets/fonts` | SIL Open Font License, see `licenses` |
