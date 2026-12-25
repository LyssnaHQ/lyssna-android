# Lyssna for Android

Lyssna for Android adds the Lyssna lyrics view, launcher name, and microphone icon to a single Spotify APK. The Android build follows the one-app design of [Lyssna for iOS](https://github.com/LyssnaHQ/lyssna-iOS).

## Build the APK

Use Windows with JDK 17 or newer, Node.js, Android SDK Platform 36, and SDK Build Tools 36.0.0. Supply the APKs from an authorized Spotify 9.2.4.2659 Android build. The OnePlus test build uses the arm64 APK set. `-SpotifyInput` takes the folder of split APKs or one merged APK.

The build imports the desktop lyrics renderer from [lyssna-app](https://github.com/LyssnaHQ/lyssna-app) and the TTML parser from [lyssna-lyrics](https://github.com/LyssnaHQ/lyssna-lyrics). Check out both repositories and run `npm ci` in the desktop checkout. The script looks for sibling folders named `Lyssna` and `lyssna-lyrics` unless you pass `-DesktopSource` and `-TtmlSource`.

```powershell
.\tweak\Build-LyssnaApk.ps1 -SpotifyInput 'C:\path\to\spotify-apks'
```

The script writes `build/tweak/Lyssna-<version>.apk`, using the version in `VERSION`, signed with the Android debug key. Its package ID is `org.lyssna.android`, so it installs beside Spotify.

The player and the fullscreen lyrics use Lyssna's synced lyrics and contributor credits. When the catalogue has no match, the lyrics view says so. The microphone button beside the queue opens the fullscreen lyrics, and the current lines show above the song title. Tap a Canvas video in Now Playing to open it in a larger view when the track exposes a video URL.

## Settings

Open settings from **Lyssna Settings** in the side menu (tap your picture), from the ⋯ button on the fullscreen lyrics, or by holding the Lyssna icon on the home screen. **Check for updates** in the side menu brings back an update you dismissed.

- **Appearance:** background, artwork, credits, font, size, letter case, duet layout, Highlighter, Space Gravity, Lyric pulse, translations, romanization, snowfall and animator presets.
- **Timing:** scrolling, word timing estimates, and a delay for all songs or the current one.
- **Sources:** turn Lyssna Lyrics, Apple Music, lrc.red and Spotify on or off and set their order. lrc.red and Spotify only fill gaps, and lrc.red’s AI syncs are never used.
- **Spotify declutter:** show the Now Playing lyrics card (off by default), hide the lines above the song title, or stop a tap from expanding Canvas.
- **Settings transfer:** import and export the same settings file Lyssna for desktop uses.
- **Lyssna account:** sign in through lyssna.org and turn on **Sync settings** to keep settings, song delays and animator presets the same in every Lyssna app. Settings only Android has, such as the declutter options, stay on the device, apart from the lyrics card.
- **Updates:** the installed versions of Lyssna and Spotify, and whether to check for new ones.

## Updates

A release build asks `updates.lyssna.org` for a new version when it starts and every six hours after that. A strip above the mini player says one is out; tapping it shows the release notes and screenshots, and the X hides it until the next version. Nothing downloads until **Update** is pressed. The app checks the release against Lyssna's Ed25519 key and the APK against the signed size and SHA-256 before handing it to Android's installer. One APK holds both Lyssna and Spotify, so an update can bring either.

Android only installs an update signed with the same key as the installed app, so every release needs the same keystore. Create it once, outside the repository, and back it up:

```powershell
keytool -genkeypair -keystore C:\path\to\lyssna-release.jks -alias lyssna -dname 'CN=Lyssna' -keyalg RSA -keysize 4096 -validity 10950
```

To release, raise `VERSION`, write `release-notes/<version>.md`, and build with the keystore:

```powershell
$env:LYSSNA_KEYSTORE_PASSWORD = Read-Host 'Keystore password' -MaskInput
.\tweak\Build-LyssnaApk.ps1 -SpotifyInput 'C:\path\to\spotify-apks' -Keystore 'C:\path\to\lyssna-release.jks'
```

`docs/UPDATES.md` in lyssna-app describes how to publish the APK. Builds without a keystore never check for updates.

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
