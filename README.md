# Music Converter (Android)

Android port of the desktop "YouTube Playlist Converter": paste a playlist link, extract the
songs, and convert every one to a 192 kbps MP3. Files are saved to **Music/MusicConverter**.

## Build the debug APK

The APK is signed automatically with the standard Android **debug keystore** - there is no
signing config to set up and nothing to upload anywhere.

### Option A - Android Studio (easiest)
1. Install Android Studio (it brings its own JDK 17 and the Android SDK).
2. `File > Open` and pick this folder. Wait for the Gradle sync to finish.
3. `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
4. Output: `app/build/outputs/apk/debug/app-debug.apk`

### Option B - command line
Needs JDK 17+, the Android SDK (`ANDROID_HOME` set, platform 35) and Gradle 8.10+ installed once:
```
gradle wrapper --gradle-version 8.10.2     # one-time: creates ./gradlew
./gradlew assembleDebug                    # gradlew.bat on Windows
```

### Option C - no local setup (GitHub Actions)
Push this folder to a GitHub repo. `.github/workflows/build-apk.yml` builds the APK on every
push (or via *Actions > Build debug APK > Run workflow*); download it from the run's artifacts.

### Install on your phone
Copy `app-debug.apk` to the phone and open it (allow "Install unknown apps" for your file
manager/browser), or with USB debugging on: `adb install app/build/outputs/apk/debug/app-debug.apk`

### CPU architectures
Default build bundles **arm64-v8a** only (virtually all modern phones). For older 32-bit
phones or an x86 emulator:
```
./gradlew assembleDebug -Pabis=arm64-v8a,armeabi-v7a,x86_64
```
(Each extra architecture adds tens of MB to the APK.)

## Using it
- Paste a playlist URL and tap **Extract Playlist**, or **share** a playlist from the YouTube
  app to "Music Converter" - it fills the link and extracts automatically.
- **Start Conversion** runs in a foreground service (notification with a Stop button), so it
  keeps going with the screen off or the app in the background.
- Already-converted songs are skipped on re-runs, so Stop/resume and crashes are safe.
- Menu (top right): **Update yt-dlp** and **Reset history**. yt-dlp also auto-updates at most
  once a day. If downloads suddenly start failing, update it - YouTube changes often.
- First launch takes a few seconds while yt-dlp/Python/FFmpeg are unpacked.
- For very long playlists, set the app's battery usage to *Unrestricted* so Android doesn't
  throttle it.

## How the desktop code maps over

| Desktop (Python)                     | Android (Kotlin)                                             |
|--------------------------------------|--------------------------------------------------------------|
| `playlist.py` `extract_playlist`     | `Engine.extractPlaylist` (yt-dlp `--flat-playlist`)          |
| `website.py` `submit_song`           | `Engine.downloadMp3` (`-x --audio-format mp3 192K`)          |
| `converter.py` filename + skip logic | `MusicLibrary.fileName`, `Storage`, `Converter.runConversion`|
| `playlist.csv` / `processed.csv`     | `playlist.json` / `processed.jsonl` in app-private storage   |
| `downloads/` folder                  | `Music/MusicConverter` via MediaStore                        |
| `ui.py` (Tkinter + threads)          | `MainScreen.kt` (Jetpack Compose) + `Converter` (coroutines) |
| Bundled `ffmpeg.exe`                 | `youtubedl-android` ffmpeg module (no separate download)     |
| `reset.py`                           | menu > Reset history (does not delete your MP3s)             |
| PyInstaller `.spec`                  | Gradle build                                                 |

Small behavior differences: the artist falls back to the channel name (without " - Topic")
when YouTube gives no artist; private/deleted videos are left out of the list; a single video
link works as a one-song "playlist".

## Requirements
Android 10 (API 29) or newer.

## Troubleshooting
- **Compile error mentioning `YoutubeDL.UpdateChannel` or `execute(...)`**: those come from the
  `youtubedl-android` library (0.18.1). Check the signature in that version's source and adjust
  the call in `Engine.kt`.
- **Downloads fail for every song**: tap *Update yt-dlp*; check the device has internet.
