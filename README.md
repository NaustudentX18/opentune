<p align="center">
  <img src="branding/logo.svg" width="120" alt="OpenTune"/>
</p>

<h1 align="center">OpenTune</h1>

<p align="center">
  <strong>Free, open-source Android music studio.</strong><br>
  Unlimited tracks. All effects. Free mastering. Per-track stems. Zero ads. Zero accounts. Zero token metering.
</p>

<p align="center">
  <a href="https://github.com/NaustudentX18/opentune/releases/latest"><img src="https://img.shields.io/github/v/release/NaustudentX18/opentune?style=flat-square&label=download" alt="Release"/></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square" alt="License"/></a>
  <img src="https://img.shields.io/badge/min%20SDK-28%20(Android%209%2B)-green?style=flat-square" alt="Min SDK"/>
  <img src="https://img.shields.io/badge/target%20SDK-35-orange?style=flat-square" alt="Target SDK"/>
</p>

---

## What is OpenTune?

OpenTune is a multitrack music studio for Android that gives you everything BandLab puts behind a paywall — for free, forever.

| Feature | BandLab | OpenTune |
|---|---|---|
| Track limit | 32 (member) | **Unlimited** |
| AutoPitch / Voice Cleaner | Premium | **Free** |
| Mastering presets | Member-only | **Free** |
| Stem export | Member-only | **Free** |
| Ads | Yes | **None** |
| Account required | Yes | **None** |
| AI token metering | Yes | **None** |

## Features

- **Multitrack recording** — unlimited simultaneous tracks
- **Effects chain** — pitch shift, time stretch, reverb, compressor, parametric EQ, limiter — all free
- **Mastering** — studio-grade mastering chain, no membership needed
- **Export** — WAV and M4A (AAC) formats
- **Project save/load** — JSON project files, your work stays yours
- **No internet required** — core studio works fully offline

## Screenshots

| Recorder | Mixer | Mastering | Export | Projects |
|---|---|---|---|---|
| ![Recorder](docs/screenshots/01-recorder.png) | ![Mixer](docs/screenshots/02-mixer.png) | ![Mastering](docs/screenshots/03-mastering.png) | ![Export](docs/screenshots/04-export.png) | ![Projects](docs/screenshots/05-projects.png) |

## Installation

1. Download the latest APK from [Releases](https://github.com/NaustudentX18/opentune/releases/latest)
2. Enable "Install from unknown sources" on your Android device
3. Install the APK

> **Note:** Debug builds use the Android debug keystore. For production use, build from source with your own signing key.

## Building from source

### Prerequisites

- Java 17+ (JDK)
- Android SDK (API 35)
- Gradle 8.10+ (or use the included wrapper)

### Build

```bash
git clone https://github.com/NaustudentX18/opentune.git
cd opentune

# Set your Android SDK path
echo "sdk.dir=/path/to/your/Android/Sdk" > local.properties

# Build debug APK
./gradlew assembleDebug

# Build release APK (requires signing config)
./gradlew assembleRelease
```

The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

## Changelog

### v0.2.0
- Playback: AudioTrack-based play/stop for recorded takes
- Export: WAV and M4A (AAC) via MediaCodec; share sheet integration
- Mixer: per-track effects chain editor (pitch, reverb, compressor, limiter) with apply-in-place
- Mastering: compressor/limiter/output-gain chain
- Projects: JSON save/load with load-restore
- Stem export: per-track WAV + M4A stems
- FileProvider-based sharing
- Unit tests for effects chain and project round-trips

## Architecture

```
app/src/main/java/app/opentune/studio/
├── audio/
│   ├── core/           # Pure Kotlin interfaces — the engine swap boundary
│   └── tarsos/         # TarsosDSP implementation (AudioRecord, DSP chain)
├── export/             # WAV/M4A encoders
├── project/            # Project save/load (JSON)
└── ui/                 # Jetpack Compose screens
```

**audio-core** is pure Kotlin with no Android imports. The TarsosDSP engine sits behind an interface boundary, so a native Oboe/miniaudio engine can be swapped in for v2 without touching UI or project code.

## Dependencies

| Library | Purpose | License |
|---|---|---|
| [TarsosDSP](https://github.com/JorenSix/TarsosDSP) | Audio DSP (pitch, time, effects) | Apache-2.0 |
| Jetpack Compose | UI | Apache-2.0 |
| AndroidX | Core, Activity, Lifecycle | Apache-2.0 |

No Firebase. No analytics. No ads SDK. No account system.

## License

OpenTune is released under the [Apache License 2.0](LICENSE).

## Contributing

Contributions welcome. Please open an issue first to discuss what you would like to change.

## Acknowledgments

- [TarsosDSP](https://github.com/JorenSix/TarsosDSP) — the DSP engine that makes this possible
- [BandLab](https://www.bandlab.com) — inspiration for the feature set (no affiliation)