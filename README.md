<p align="center">
  <img src="branding/logo.svg" width="120" alt="OpenTune"/>
</p>

<h1 align="center">OpenTune</h1>

<p align="center">
  <strong>Free, open-source Android music studio.</strong><br>
  Unlimited tracks. Non-destructive mixing. All effects. Free mastering. Mixdown + per-track stems. Audio import. Zero ads. Zero accounts. Zero token metering.
</p>

<p align="center">
  <a href="https://github.com/NaustudentX18/opentune/releases/latest"><img src="https://img.shields.io/github/v/release/NaustudentX18/opentune?style=flat-square&label=download" alt="Release"/></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square" alt="License"/></a>
  <img src="https://img.shields.io/badge/min%20SDK-28%20(Android%209%2B)-green?style=flat-square" alt="Min SDK"/>
  <img src="https://img.shields.io/badge/target%20SDK-35-orange?style=flat-square" alt="Target SDK"/>
</p>

---

## What is OpenTune?

OpenTune is a multitrack music studio for Android that gives you the core BandLab workflow — record, import, mix, master, export — completely free and offline.

| Feature | BandLab | OpenTune |
|---|---|---|
| Track limit | 32 (member) | **Unlimited** |
| Non-destructive effects chains | Basic | **Per-track chain, presets, always non-destructive** |
| Mixer (gain / pan / mute / solo) | Yes | **Yes, free** |
| Mastering presets | Member-only | **Free** |
| Mixdown export (WAV + M4A) | Yes | **Yes, free** |
| Stem export | Member-only | **Free** |
| Audio import (WAV, MP3, M4A, AAC, OGG) | Yes | **Yes, via system picker** |
| Session resume / autosave | Cloud account | **Local autosave, no account** |
| Ads / accounts / telemetry | Yes | **None** |
| Works offline | Partial | **Fully** |

## Features (v1.0.0)

- **Recorder** — streaming mic capture to disk (no RAM limit), live elapsed timer + input level meter, take list with waveform preview, duration, play/stop, rename and delete. Recorded takes are saved as `take-<ts>.wav` in app-private storage.
- **Import** — bring in audio from the device with the system picker (WAV, MP3, M4A/AAC, OGG/FLAC — anything Android's decoder supports). Imported files are normalized to mono 44.1 kHz 16-bit WAV.
- **Mixer** — per-track **Volume** (−24…+12 dB), **Pan**, **Mute** and **Solo**, plus a non-destructive effect chain: Pitch (−12…+12 st), Reverb (wet/decay), Compressor (threshold/ratio), Limiter ceiling and 3-band EQ, with one-tap presets (Clean / Vocal / Guitar / Drums / Bass). Preview any track through its chain, or render the full mix.
- **Mastering** — dedicated master bus with presets (Balanced / Warm / Bright / Loud / Bypass) and sliders for compressor, limiter, 3-band EQ and output gain. Applied at mixdown/export, never destructively.
- **Export** — mixdown (stereo WAV or M4A/AAC), selected track (WAV/M4A), or per-track stems (WAV/M4A, each through its own chain) with Android share sheet. No MP3 encoder dependency: M4A/AAC is the compressed format.
- **Projects** — save the session as versioned JSON (tracks, effect chains, mixer settings, master bus), load, rename, delete, or start a new session. Session state autosaves so a cold start resumes where you left off; projects with missing source files report what is missing.
- **DSP** — pure-Kotlin, no NDK: WSOLA time-stretch and pitch-shift, Schroeder reverb, attack/release compressor, RBJ peaking EQ, limiter, flat gain, constant-power stereo mixdown with solo/mute, waveform peak extraction. Golden-tested on the JVM.
- **Zero network** — no INTERNET permission. Only `RECORD_AUDIO` is requested.

## Screenshots

| Recorder | Mixer | Mastering | Export | Projects |
|---|---|---|---|---|
| ![Recorder](docs/screenshots/01-recorder.png) | ![Mixer](docs/screenshots/02-mixer.png) | ![Mastering](docs/screenshots/03-mastering.png) | ![Export](docs/screenshots/04-export.png) | ![Projects](docs/screenshots/05-projects.png) |

## Installation

1. Download the latest APK from [Releases](https://github.com/NaustudentX18/opentune/releases/latest)
2. Enable "Install from unknown sources" on your Android device
3. Install the APK

> The release APK is signed with the project's dev key (kept in the repo for v1.x). Rotate to a private key before a store release.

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

# Unit tests (DSP, renderer, project store, session)
./gradlew test

# Build debug APK
./gradlew assembleDebug

# Build release APK (minified, signed with the repo dev key by default)
./gradlew assembleRelease
```

Signing overrides for CI / a real release key: `OPENTUNE_STORE_FILE`, `OPENTUNE_STORE_PASSWORD`, `OPENTUNE_KEY_ALIAS`, `OPENTUNE_KEY_PASSWORD` environment variables, or a `keystore.properties` file in the repo root.

The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`; the release APK at `app/build/outputs/apk/release/app-release.apk`.

## Changelog

### v1.0.0
- Non-destructive project model: per-track gain/pan/mute/solo + effect chains + master bus, saved as JSON v2 (v1 projects still load), session autosave/resume
- Rewritten DSP: WSOLA time-stretch, correct length-preserving pitch shift, Schroeder reverb (RT60), attack/release compressor, 3-band EQ, limiter, flat gain, stereo constant-power mixdown with mute/solo, waveform peaks
- Streaming recorder (disk-backed, unbounded duration, live peak + timer) and streaming playback (small AudioTrack buffer, completion callback)
- Audio import from the system picker (direct WAV path + MediaExtractor/MediaCodec decode for MP3/M4A/AAC/OGG/FLAC), normalized to 44.1 kHz mono WAV
- M4A/AAC exporter: stereo-aware, 192 kbps, streaming from disk
- Redesigned Compose UI: dark studio theme, waveform cards, level meter, presets, non-destructive mixer controls, mastering preview, export screen (mix / track / stems × WAV / M4A + share), projects screen (save/load/rename/delete/new)
- 55 JVM unit tests (DSP golden, renderer, project store, session)
- CI workflow (tests + debug/release builds, release APK artifact)
- Minimum permissions: `RECORD_AUDIO` only

### v0.3
- Session persistence, streaming M4A export, golden DSP tests (compressor/limiter fixes), UI progress indicator

### v0.2.0
- Playback, WAV/M4A export, effects chain, projects save/load, stem export, FileProvider sharing

### v0.1.0
- Initial scaffold: recorder, project structure, branding

## Architecture

```
app/src/main/java/app/opentune/studio/
├── App.kt                      # app-lifetime engine + session singletons
├── MainActivity.kt             # OpenTuneTheme + MainScreen
├── audio/
│   ├── core/                   # pure Kotlin, no Android imports (JVM-testable)
│   │   ├── Effect.kt           # Effect, EffectChain, ChainParams, presets
│   │   ├── AudioEngine.kt      # device IO boundary + MixInput
│   │   ├── Dsp.kt              # DSP primitives, stereo mix, WAV I/O, peaks
│   │   └── Renderer.kt         # file pipeline: renderTrack, renderMix, peaks
│   ├── engine/                 # AndroidAudioEngine (streaming AudioRecord/AudioTrack)
│   └── android/                # AudioImporter (SAF → 44.1k mono WAV)
├── export/                     # WavExporter, M4aExporter (MediaCodec AAC)
├── project/                    # Project model, MasterSettings/presets, ProjectStore (JSON v2 + v1 compat)
├── session/                    # StudioSession (observable state, autosave, project ops)
└── ui/                         # Compose: Theme, Components, 5 screens, ShareUtils
```

`audio/core` is pure Kotlin with no Android imports; the Android engine sits behind the `AudioEngine` boundary, so a native Oboe/miniaudio engine can be swapped in later without touching UI, DSP or project code.

## Dependencies

| Library | Purpose | License |
|---|---|---|
| Jetpack Compose (BOM 2024.12.01) | UI | Apache-2.0 |
| AndroidX Core / Activity / Lifecycle | App plumbing | Apache-2.0 |
| Material Icons Extended | UI icons | Apache-2.0 |

No Firebase, analytics, ads SDK, account system, or audio-codec third-party libraries. All DSP is implemented in-repo.

## Testing

- `./gradlew test` — 55 JVM unit tests: DSP (pitch, time-stretch, reverb, compressor, limiter, EQ, gain, mix, peaks, WAV I/O), Renderer (track/mix/stems/peaks/duration), ProjectStore (v2 round-trip, v1 migration, unknown effects), StudioSession (autosave/restore/rename/delete/projects/load-missing), EffectChain/presets.
- Emulator end-to-end smoke covered in `docs/HANDOVER5.md`: import via SAF, record/stop/save, rename/delete, mixer preset + render, mastering preset + preview, mix/track/stem export (WAV + M4A), project save/new/load/rename, cold-start restore.

## Non-goals for v1.x

No cloud, social/collab, AI, MIDI, timeline arrangement, overdub monitoring, MP3 encoding, NDK/Oboe, or store submission (see `docs/ATTACK-PLAN-v1.md` and `docs/HANDOVER5.md`).

## License

OpenTune is released under the [Apache License 2.0](LICENSE).

## Contributing

Contributions welcome. Please open an issue first to discuss what you would like to change.

## Acknowledgments

- [BandLab](https://www.bandlab.com) — inspiration for the feature set (no affiliation)
