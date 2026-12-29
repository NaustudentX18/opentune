# OpenTune — Handover #5: v1.0.0 Shipped

**Date:** 2026-12-29
**Status:** v1.0.0 implemented, tested, built, smoke-verified on emulator (debug + release APK), committed, pushed to `origin` (`opentune-v0.2` and fast-forwarded `main`), tagged `v1.0.0`, GitHub Release with APK asset.
**Audit + plan:** `docs/ATTACK-PLAN-v1.md` (full v1.0 audit, architecture, slices, non-goals).
**Do not re-litigate:** M4A/AAC-only compressed export (no MP3 deps), Apache-2.0, no NDK, pure-Kotlin DSP in `audio/core`.

---

## 1. What shipped (v1.0.0)

| Area | Shipped |
|---|---|
| **Model** | `ProjectTrack` (id, name, sourceFile, gainDb, pan, muted, solo, chain, imported), `MasterSettings` (+ `MasterPresets` Balanced/Warm/Bright/Loud/Bypass), `Project` JSON **v2** with v1 backward-compat loading in `ProjectStore` (unknown effects skipped, missing fields defaulted). |
| **DSP** (`audio/core/Dsp.kt`) | WSOLA time-stretch (Hann OLA + correlation search), length-preserving pitch shift, Schroeder reverb (4 combs + 2 allpass, RT60 decay), attack/release peak compressor (dB gain law, ratio 1 transparent, below-threshold bit-exact), RBJ peaking EQ, limiter (32768 full-scale), flat gain, stereo constant-power pan mix with solo/mute + master chain per channel, peak envelope extraction, 16-bit PCM WAV mono/stereo read/write + header helpers. |
| **Renderer** (`audio/core/Renderer.kt`) | `renderTrack` (mono 44.1k, chain, resample), `renderMix` (stereo 44.1k, all mix settings + master; missing files skipped), `peaks`, `durationMs` (headers only). |
| **Engine** (`audio/engine/AndroidAudioEngine.kt`) | Disk-backed streaming recording: 44-byte placeholder → append PCM chunks on daemon thread → patch RIFF/data sizes on stop; live `recordingPeak`; tiny (≈8 KB) streaming playback buffer with generation-guarded `onComplete`. |
| **Import** (`audio/android/AudioImporter.kt`) | SAF URI → temp file: direct WAV normalization path; otherwise MediaExtractor + MediaCodec decode (16-bit + float PCM handled) → mono → resample 44.1k → `import-<ts>.wav`; clears temp files; `IOException` with cause. |
| **Export** | `WavExporter` (validated copy), `M4aExporter` (streaming AAC-LC 192 kbps, stereo-aware, single `RandomAccessFile`, EOS sequencing). |
| **Session** (`session/StudioSession.kt`) | Observable `tracks`/`selectedId`/`master`/`projectName`/`currentProjectFile`; autosave to `files/session.json` on every mutation; `restore()` loads autosave + scans `take-*.wav`/`import-*.wav` + drops missing; add/remove (only deletes inside filesDir)/rename (renames file)/update; save/load projects with missing-file reporting; `clearSession`. |
| **UI** | Dark studio theme (`Theme.kt`), shared components (`Waveform`, `rememberPeaks`, `LabeledSlider`, `LevelMeter`, `StatusBanner`, `EmptyState`), 5-tab nav. Recorder (record/stop timer+meter, import, take cards w/ waveform/duration/play/select/rename/delete). Mixer (volume/pan/mute/solo, effect presets + 10 sliders bound to chain, FX preview, mix render + share). Mastering (presets, sliders, mastered preview). Export (mix/track/stems × WAV/M4A + share, export history). Projects (save dialog, list w/ metadata, load, rename, delete, new session). |
| **Release hygiene** | `versionName 1.0.0` / `versionCode 3`; signing overrides via env (`OPENTUNE_STORE_*`, `OPENTUNE_KEY_*`) or `keystore.properties` with repo dev key fallback; TarsosDSP dependency + repo removed (was never imported); `.github/workflows/android.yml` (tests + debug/release builds + APK artifact); README rewritten; screenshots refreshed from emulator; only `RECORD_AUDIO` permission; FileProvider root path fixed. |

### Audit bugs fixed (see `docs/ATTACK-PLAN-v1.md` §1)

- **D1/D2** pitch shift length was `N·factor²` and `timeStretch` copied unwindowed grains → replaced with WSOLA + correct pitch→resample direction; tests pin length & frequency.
- **D3/D6** compressor attack unused + hardcoded 44100 → real attack/release envelope at the given rate.
- **D4** reverb was one delay line → Schroeder RT60 reverb.
- **D5** mix hard-clipped mono 1:1 → stereo gain/pan/mute/solo + master chain.
- **D7** stereo WAVs misread as mono → channel-aware parser.
- **E1–E5** boxed in-RAM recording, whole-file AudioTrack buffer, main-thread stop/playback join → streaming engine (verified 156 KB take from a 1.7 s emulator recording).
- **E6** no import → SAF importer (verified importing a 2 s test tone).
- **E7** dead TarsosDSP dependency removed.
- **P1–P7** bare-file session/global state, empty saved chains, destructive effects, mixes-as-tracks, lost imports on cold start → non-destructive `StudioSession` + JSON v2 + autosave (verified rename/delete/preset persistence in `session.json`).
- **U1–U10** default purple theme, no waveform/meter/timer, destructive mixer sliders, mastering-on-take, no mix export, broken FileProvider paths for stems, silent errors, "OpenTune" nav label → fixed (nav label now "Record", root FileProvider path, non-destructive UI, presets, progress, status banners).

---

## 2. Verification receipts (this session, after last edit)

### Tests & builds
- `./gradlew test` → **55/55 green** (`DspTest` 29, `EffectChainTest` 8, `RendererTest` 6, `ProjectStoreTest` 4, `StudioSessionTest` 8), 0 failures/errors/skips.
- `./gradlew assembleDebug assembleRelease` → **BUILD SUCCESSFUL**.
- Release APK: `app/build/outputs/apk/release/app-release.apk`, **2,608,157 bytes**, package `app.opentune.studio`, versionCode **3**, versionName **1.0.0**, minSdk 28 / target 35, permissions: `RECORD_AUDIO` (+ AndroidX `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`), label `OpenTune`.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (56.7 MB, includes Compose tooling).

### Emulator end-to-end smoke (AVD `test`, Pixel 5, android-35 x86_64, debug APK)
- **Import via SAF**: pushed `/sdcard/Download/tone.wav` (2 s 440 Hz) → picker → `Imported: import-1798526867653.wav`; pulled file = `RIFF ... WAVE audio, Microsoft PCM, 16 bit, mono 44100 Hz`, 176,444 bytes.
- **Record**: tap Record → timer + level meter live → Stop & Save → `Saved: take-1798526975200.wav`, 156,332 bytes, valid mono 44.1k RIFF WAV; duration shows `0:01`.
- **Mixer**: opened Effects, applied `Vocal` preset → `session.json` chain has EQ/comp/reverb/limiter; `Render mix` → `renders/mix-*.wav` = `RIFF ... PCM, 16 bit, stereo 44100 Hz` (352,844 bytes = exact 2 s stereo).
- **Mastering**: tapped `Loud` preset → `session.json` master `{compThresholdDb:-16, compRatio:4, limiterCeilingDb:-0.5, eqBassDb:1.5, eqMidDb:1, eqTrebleDb:1.5, outputGainDb:3}`; `Preview mastered mix` → `renders/master-preview.wav` 352,844 bytes.
- **Export**: Mix M4A → `exports/mix-*.m4a` 51,157 bytes = `ISO Media, MP4 v2 [ISO 14496-14]`, share sheet `Sharing 1 file`; Track WAV → `take-...-*.wav` 156,332 bytes + share sheet; Stems WAV → 7 stem files in `stems/` (multi-share `Sharing 7 files`).
- **Projects**: Save project dialog → `DemoSong` (7 tracks + Loud master in `projects/project-*.json`), `New session` → autosave 0 tracks, `Load` → `Loaded: DemoSong (7 tracks, 0 missing)`, rename → `My Track`, cold start (force-stop + relaunch) → Recorder shows `7 takes`.
- **Take ops**: Rename take → dialog → `Renamed to Lead Guitar`, file `Lead Guitar.wav` on disk + `session.json` updated; Delete take → confirm → file removed, `6 takes`, status `Deleted take-...`.
- **Stability**: `adb logcat -d -s AndroidRuntime:E` → **0 FATAL EXCEPTION** across all flows.

### Release APK smoke (R8-minified)
- Uninstalled debug, installed `app-release.apk`, granted RECORD_AUDIO, launched → Recorder rendered, record 1.5 s → Stop & Save → `Saved: take-1798527469547.wav`, `1 takes`, 0 FATAL. (Release APK is not debuggable, so `run-as` file inspection is unavailable — verified via UI.)

### Screenshots
`docs/screenshots/01-recorder.png` … `05-projects.png` refreshed from the emulator with real takes, an applied Vocal preset, Loud master, and saved projects.

---

## 3. Environment & gotchas (for the next session)

- Build: `export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java)))) && export ANDROID_HOME=~/Android/Sdk`; then `./gradlew test assembleDebug assembleRelease`.
- Gradle Kotlin daemon still prints benign `e: Daemon compilation failed: null` and falls back — ignore unless the build actually fails.
- **AudioRecord ByteBuffer read is unsupported** (`AudioRecord-JNI: Buffer direct access is not supported, can't record`) — must use `read(ShortArray, offset, size)`. Fixed in `recordLoop`.
- **Do not open `FileOutputStream(temp)` after writing a placeholder header** — it truncates the file to 0. The placeholder header is now written through the same `BufferedOutputStream` that appends PCM.
- `StudioSession.master` property setter clashes with a `fun setMaster(...)` at the JVM signature level (`platform declaration clash`) — the mutator is `updateMaster(settings)`.
- Compose gotchas re-confirmed: no `LazyColumn` inside `verticalScroll`; `FlowRow` needs `@OptIn(ExperimentalLayoutApi::class)`; `androidx.compose.foundation.layout.weight` is NOT an importable symbol (RowScope/ColumnScope member); `Icon` on `NavigationBarItem` colors via `NavigationBarItemDefaults.colors`.
- Emulator test state: AVD `test` has leftover old 44-byte takes from v0.2/v0.3 sessions plus this session's imported/recorded takes and `DemoSong`/`My Track` project; harmless. Release APK currently installed on the emulator.
- Android API 29+ overloads (`MediaFormat.getInteger(key, default)`) avoided — use `containsKey` + `getInteger(key)` for minSdk 28.
- Subagent model routing: `modelRoles.task` was switched **session-only** to `xai-oauth/grok-4.7` for this session (not persisted to `~/.omp/agent/config.yml`); default remains `mac/qwen4-uncensored:high` which has a concurrency limit of 2 (fan out 1 at a time on the Mac provider or use SuperGrok).

## 4. What's left / next session

Ordered, each independently shippable:

1. **Real-device audio validation** (biggest remaining unverified surface): physical Android phone — mic recording (real audio not emulator silence), playback latency/quality, long take (10+ min) streaming record + M4A encode, import of MP3/M4A/OGG/FLAC via picker, stereo mix/stem listening tests.
2. **Store/release prep** (awaits Forest's call): rotate signing key (repo dev key is fine for v1.x direct APK), package collision check `app.opentune.studio`, F-Droid/Play metadata, listing name, privacy policy (none needed — no network), fastlane/CI release workflow.
3. **v1.1 candidates** (not required for v1.0): metronome + count-in, overdub monitoring, timeline/arrangement with clips, trim/fade/split, undo/redo, export to Downloads via MediaStore, streaming mix render for very long projects (current render loads all tracks in RAM), waveform during recording, per-take gain automation, project import/export ZIP, optional MP3 export via a pure-JVM encoder (decision needed), native Oboe low-latency engine behind `AudioEngine`.
4. **Docs**: keep `docs/ATTACK-PLAN-v1.md` as the v1.0 record; add release notes for future versions.

## 5. Quick-start for the next session

```bash
cd ~/Work/projects/opentune
git status && git log --oneline -3
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export ANDROID_HOME=~/Android/Sdk
./gradlew test                       # 55/55
./gradlew assembleDebug assembleRelease
# Emulator (if not already running as service `emulator`):
#   ~/Android/Sdk/emulator/emulator -avd test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot &
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.opentune.studio/.MainActivity
```

## 6. Open decision points (Forest)

1. **Store target** (Play vs F-Droid vs GitHub-only) and listing name ("OpenTune" vs "OpenTune Studio").
2. **Signing key rotation** before any store publish (current `opentune-release.jks` committed with password `opentune`; env overrides documented in README).
3. **MP3 export** — recommendation stands: M4A/AAC only (zero deps). Confirm if you want a pure-JVM MP3 encoder added later.
4. **v1.0.0 GitHub Release** — created with `app-release.apk`; adjust release notes if you want different copy.
