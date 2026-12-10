# YouTube Music AI DJ

A standalone native **Android & Android Auto** media application (Kotlin + Jetpack Compose + Media3/ExoPlayer) that wraps YouTube Music audio with a **Gemini-powered AI Radio DJ**.

## Features (Planned & In Progress)
- **Native Android Auto Media Player**: Built on Jetpack Media3 (`MediaLibraryService` + `ExoPlayer`) with Android Auto browse tabs and Now Playing custom action buttons.
- **YouTube Music Integration**: Uses `InnerTubeX` behind a swappable `YouTubeMusicClient` interface with encrypted in-app WebView login for Liked Songs, Listening History, Playlists, and Premium audio.
- **Gemini AI Director + Spoken DJ**: Structured JSON music curation (`gemini-3.8-flash`) paired with expressive spoken radio transitions (`gemini-3.8-flash-lite-tts` with on-device Android TTS fallback).
- **Adaptive Skip & Jamming Brain**: Real-time `SessionMoodTracker` stays locked in when you're jamming out and automatically pivots musical direction when you skip multiple tracks.
- **Voice Playback**: The app is installed as **AI DJ**. With AI DJ selected in Android Auto, say “Hey Google, play blues.” AI DJ handles Android's media search requests without listening to your microphone. Whether Gemini on the phone routes a request to AI DJ depends on Google's supported media providers.

## Module Structure
- `:app` — Android entry point, Jetpack Compose UI, Hilt wiring, Android Auto manifest
- `:core:model` — Shared pure-Kotlin domain models (`Track`, `VibeProfile`, `TrackOutcome`, `AppSettings`)
- `:core:database` — Room SQLite database for listening telemetry, saved stations, cooldowns, and taste memory
- `:core:datastore` — Android Keystore / Tink AEAD encrypted credentials & DataStore settings
- `:data:ytm` — Swappable `YouTubeMusicClient` interface, `InnerTubeX` adapter, and track grounding resolver
- `:data:gemini` — Gemini Director structured-output client and Gemini TTS synthesizer
- `:engine:dj` — Pure-Kotlin `SessionMoodTracker`, `QueueCoordinator`, and `DjScriptScheduler`
- `:playback` — Media3 `MediaLibraryService`, lazy `ResolvingDataSource` for YTM streams, Android Auto browse tree & media-session voice search

## Building Locally
Requires JDK 21 and Android SDK (API 35/36).

```bash
./gradlew :app:assembleDebug
./gradlew test
```

## Testing on Android Auto
1. **Desktop Head Unit (DHU)**:
   - Install Android Auto Desktop Head Unit from Android SDK Manager.
   - Start Android Auto head unit server on your phone (Developer Settings → *Start head unit server*).
   - Forward port and launch DHU:
     ```bash
     adb forward tcp:5277 tcp:5277
     $ANDROID_HOME/extras/google/auto/desktop-head-unit
     ```
2. **In-Car Sideloading**:
   - Install the debug APK on your phone (`adb install app/build/outputs/apk/debug/app-debug.apk`).
   - Open **Android Auto** settings on your phone → scroll to **Version** and tap 10 times to enable Developer Settings → open **Developer Settings** → enable **Unknown sources**.

> **Disclaimer**: This is a personal-use project relying on unofficial YouTube Music InnerTube APIs. It is not affiliated with or endorsed by Google or YouTube.
