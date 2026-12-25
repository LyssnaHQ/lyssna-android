# Lyssna for Android

Lyssna for Android adds the Lyssna lyrics view, launcher name, and microphone icon to a single Spotify APK. The Android build follows the one-app design of [Lyssna for iOS](https://github.com/LyssnaHQ/lyssna-iOS).

## Build the APK

Use Windows with JDK 17 or newer, Node.js, Android SDK Platform 36, and SDK Build Tools 36.0.0. Supply the APKs from an authorized Spotify 9.2.4.2659 Android build. The OnePlus test build uses the arm64 APK set. `-SpotifyInput` takes the folder of split APKs or one merged APK.

The build imports the desktop lyrics renderer from [lyssna-app](https://github.com/LyssnaHQ/lyssna-app) and the TTML parser from [lyssna-lyrics](https://github.com/LyssnaHQ/lyssna-lyrics). Check out both repositories and run `npm ci` in the desktop checkout. The script looks for sibling folders named `Lyssna` and `lyssna-lyrics` unless you pass `-DesktopSource` and `-TtmlSource`.

```powershell
.\tweak\Build-LyssnaApk.ps1 -SpotifyInput 'C:\path\to\spotify-apks'
```

The script writes `build/tweak/Lyssna-0.1.0.apk`, signed with the Android debug key. Its package ID is `org.lyssna.android`, so it installs beside Spotify.

The player and the fullscreen lyrics use Lyssna's synced lyrics and contributor credits. When the catalogue has no match, the lyrics view says so. The microphone button beside the queue opens the fullscreen lyrics, and the current lines show above the song title. Tap a Canvas video in Now Playing to open it in a larger view when the track exposes a video URL.

## Settings

Open settings from the ⋯ button on the fullscreen lyrics, or hold the Lyssna icon on the home screen and choose **Lyssna settings**.

- **Appearance:** background, artwork, credits, font, size, letter case, duet layout, Highlighter, Space Gravity, Lyric pulse, translations, romanization, snowfall and animator presets.
- **Timing:** scrolling, word timing estimates, and a delay for all songs or the current one.
- **Sources:** turn Lyssna Lyrics, Apple Music and lrc.red on or off and set their order.
- **Spotify declutter:** show the Now Playing lyrics card (off by default), hide the lines above the song title, or stop a tap from expanding Canvas.
- **Settings transfer:** import and export the same settings file Lyssna for desktop uses.

## Build the lyrics module

Use JDK 17 or newer and Android SDK Platform 36. Set `ANDROID_HOME` or set `sdk.dir` in `local.properties`.

```powershell
.\gradlew.bat :lyrics:assembleRelease :lyrics:testDebugUnitTest :lyrics:lintDebug
```

The build writes `lyrics/build/outputs/aar/lyrics-release.aar`. The module includes the Lyssna microphone mark as `R.drawable.lyssna_mark`. Its Lucide license is bundled as `R.raw.lyssna_icon_license`.

## Connect lyrics to a player

1. Add `SyncedLyricsView` to the lyrics screen. Call `setLyrics(null)` when the track changes.
2. On a worker thread, call `LyssnaLyricsClient.loadSpotifyTrack(trackId)` with the track's Spotify ID. The request sends that ID to `api.lyssna.org`.
3. On the main thread, call `setLyrics` with the result if the matching track is still current. Feed the view the current playback position with `setPositionMs` during playback and after seeking.

The view follows timed lines and highlights timed words. It also displays untimed lyrics and marks instrumental tracks.
