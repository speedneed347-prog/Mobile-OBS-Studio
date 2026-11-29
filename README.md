# Mobile OBS Studio

**Mobile OBS Studio** (`com.mobileobs.studio`) is a native Android live streaming studio built with Kotlin, Jetpack Compose, OpenGL ES 2.0, Media3 ExoPlayer, hardware `MediaCodec` (H.264 / AAC-LC), `MediaMuxer`, and a self-contained RTMP 1.0 / RTMPS live publishing engine.

All video decoding, overlay compositing, audio mixing, encoding, and local recording run **100% locally on the Android device** with no mandatory VPS, relay server, or cloud backend.

---

## Core Capabilities

- **3 Streaming Destinations**:
  - **Facebook Live** (`rtmps://live-api-s.facebook.com:443/rtmp/`)
  - **YouTube Live** (`rtmps://a.rtmps.youtube.com/live2`)
  - **Custom RTMP / RTMPS** (any compatible ingest server)
- **Encrypted Credential Storage**: Stream keys are encrypted at rest with **Android Keystore AES-256-GCM**, masked in the UI, excluded from cloud backups, and automatically redacted from stream logs.
- **Local Video Streaming & Playlists**:
  - Import local video files via the zero-permission Android Storage Access Framework (`OpenDocument`).
  - Infinite single-video looping and multi-video playlists with sequential auto-advance, reordering, and continuous playlist repeat.
  - Optional live **Camera2** and **MediaProjection** screen capture sources routed through the same compositor.
- **Real-Time OpenGL ES 2.0 Overlay Compositor**:
  - Import PNG/JPG/WebP brand logos via the Android Photo Picker.
  - Drag-to-reposition, resize, and adjust opacity directly on the live preview canvas.
  - Custom text watermark with configurable size, color, opacity, and translucent backdrop pill.
  - Both logo and watermark are composited directly on the GPU into the outgoing H.264 RTMP stream and local MP4 recordings.
- **Audio Mixer & Local MP4 Recording**:
  - Real-time PCM capture from playing videos via Media3 `TeeAudioProcessor` + optional `AudioRecord` microphone mixing with live RMS dB VU meters, independent mute/volume controls, and local speaker monitor toggle.
  - Record processed output (with overlays and mixed audio) to `Movies/MobileOBSStudio` via `MediaMuxer` and `MediaStore` Scoped Storage.
- **Hardware Capability Detection & Background Streaming**:
  - Inspects actual `MediaCodecList` H.264 encoders, supported resolutions (`360p`–`1080p`), frame rates (`24`–`60 FPS`), available RAM, thermal status, and network uplink.
  - Runs inside a compliant `StreamingForegroundService` with dynamic Android 14+ foreground service types, persistent notification controls (Pause/Resume & Stop), WakeLock management, thermal safety shutdown, and configurable exponential-backoff RTMP auto-reconnection.

---

## Building Locally

### Requirements
- Android Studio Ladybug / Meerkat or newer
- JDK 17 (or JDK 11+)
- Android SDK Platform 36 (`compileSdk 36`, `minSdk 24`)

### Build Commands
```bash
# Run JVM unit tests
./gradlew :app:testDebugUnitTest

# Build Debug APK
./gradlew :app:assembleDebug

# Build Release APK & App Bundle (provide KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD env vars)
./gradlew :app:assembleRelease :app:bundleRelease
```

Outputs are generated at:
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release.apk`
- Release AAB: `app/build/outputs/bundle/release/app-release.aab`

---

## GitHub Actions CI

Push this repository to GitHub to trigger `.github/workflows/android-build.yml`, which automatically runs unit tests and builds APK & AAB artifacts on every push, pull request, or manual workflow dispatch.

---

## Open-Source Dependencies & Licenses

- **AndroidX / Jetpack Compose / Navigation / Room / Media3 ExoPlayer** — Apache License 2.0
- **Coil Compose** — Apache License 2.0
- **Kotlin Standard Library & Coroutines** — Apache License 2.0
- **OpenGL ES 2.0, MediaCodec, MediaMuxer, Camera2, MediaProjection, Android Keystore, RTMP/RTMPS Publisher** — Native Android SDK & original Kotlin implementation (zero external C++/FFmpeg binaries required).
