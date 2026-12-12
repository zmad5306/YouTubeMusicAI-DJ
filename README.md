# YouTube Music AI DJ

A standalone native **Android & Android Auto** media application (Kotlin + Jetpack Compose + Media3/ExoPlayer) that wraps YouTube Music audio with a **Gemini-powered AI Radio DJ**.

## Features (Planned & In Progress)
- **Native Android Auto Media Player**: Built on Jetpack Media3 (`MediaLibraryService` + `ExoPlayer`) with Android Auto browse tabs and Now Playing custom action buttons.
- **YouTube Music Integration**: Uses `InnerTubeX` behind a swappable `YouTubeMusicClient` interface with encrypted in-app WebView login for Liked Songs, Listening History, Playlists, and Premium audio.
- **Gemini AI Director + Spoken DJ**: Structured JSON music curation (`gemini-3.8-flash`) paired with expressive spoken radio transitions (`gemini-3.8-flash-lite-tts` with on-device Android TTS fallback).
- **Adaptive Skip & Jamming Brain**: Real-time `SessionMoodTracker` stays locked in when you're jamming out and automatically pivots musical direction when you skip multiple tracks.
- **Hands-free Driving Voice** (no Google Assistant needed, works for a sideloaded app):
  - **Drive Mode**: a microphone foreground service that lets the DJ hear you with the phone locked / Android Auto in front.
  - **Steering-wheel ⏮ = Talk to DJ** (configurable: Talk to DJ / Restart track / Previous track). Press again to send.
  - **"Hey DJ"** offline wake word (Vosk, on-device) with instant commands: *skip*, *love this*, *change it up*, *pause*, *what's playing*, *be quiet*.
  - **Conversational Live DJ**: Gemini Live (`gemini-4-live` by default) talks back and controls the music through tool calls, falling back to the classic Director + TTS path if Live is slow.
- **Voice Playback**: The app is installed as **AI DJ**. With AI DJ selected in Android Auto, say “Hey Google, play blues.” AI DJ handles Android's media search requests without listening to your microphone. Whether Gemini on the phone routes a request to AI DJ depends on Google's supported media providers.

## Module Structure
- `:app` — Android entry point, Jetpack Compose UI, Hilt wiring, Android Auto manifest
- `:core:model` — Shared pure-Kotlin domain models (`Track`, `VibeProfile`, `TrackOutcome`, `AppSettings`)
- `:core:database` — Room SQLite database for listening telemetry, saved stations, cooldowns, and taste memory
- `:core:datastore` — Android Keystore / Tink AEAD encrypted credentials & DataStore settings
- `:data:ytm` — Swappable `YouTubeMusicClient` interface, `InnerTubeX` adapter, and track grounding resolver
- `:data:gemini` — Gemini Director structured-output client, Gemini TTS synthesizer, and Gemini Live WebSocket client + DJ voice tools
- `:engine:dj` — Pure-Kotlin `SessionMoodTracker`, `QueueCoordinator`, `DjScriptScheduler`, and the offline `QuickVoiceCommandParser`
- `:playback` — Media3 `MediaLibraryService`, lazy `ResolvingDataSource` for YTM streams, Android Auto browse and media-session voice search, Drive Mode service, wake word engine and `VoiceTurnCoordinator`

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

## Hands-free Driving Setup
1. In **Settings**, sign in to YouTube Music and save your Gemini API key.
2. In **Settings → Hands-free voice**, download the offline **"Hey DJ"** model (~40 MB, one time). It also downloads on unmetered Wi-Fi when Drive Mode starts. Tap **Test voice** to check Gemini Live.
3. Add the **AI DJ Drive Mode** widget to your home screen (or long-press the app icon → **Drive Mode**).
4. Before driving, open **Home → Drive Mode** and tap **Start Drive Mode**. Grant microphone and notification access when prompted. After setup, you can also start Drive Mode from the widget or launcher shortcut directly.
5. In the car:
   - Press **⏮** on the steering wheel or tap **Talk to DJ** in Android Auto. Speak, then pause or press the same control again to send. In the phone app, **Talk to DJ** is also available on Now Playing.
   - Or just say **"Hey DJ, skip"**, **"Hey DJ, play some 90s hip hop"**, **"Hey DJ"** (then talk).
   - The Android Auto now-playing screen shows *Listening… / Thinking… / the DJ's reply*.
   - Android Auto's 🔍 search also steers the DJ.

> [!NOTE]
> Android only lets an app use the microphone in the background while a microphone foreground service is running, and that service can only be started from the visible app, a widget, a shortcut or its notification. If Drive Mode is off, the DJ will tell you to turn it on instead of silently failing.

### Device test checklist
- [ ] Drive Mode starts from the widget with the phone locked afterwards; notification shows Talk / Stop.
- [ ] Phone locked + Android Auto (or DHU): ⏮ → chime → speak → music changes; second ⏮ press submits early.
- [ ] Setting ⏮ to *Previous track* restores normal behaviour.
- [ ] With music playing: "Hey DJ, skip" / "Hey DJ, love this" / "Hey DJ, what's playing".
- [ ] "Hey DJ, play something upbeat" → Live DJ answers out loud and the queue changes; a question from the DJ re-opens the mic.
- [ ] Turn Live off → requests still work via the classic DJ (spoken DJ break).
- [ ] Drive Mode off → ⏮ speaks the "Open AI DJ and tap Drive Mode" notice.
- [ ] Android Auto search icon → query steers the station.

> **Disclaimer**: This is a personal-use project relying on unofficial YouTube Music InnerTube APIs. It is not affiliated with or endorsed by Google or YouTube.
