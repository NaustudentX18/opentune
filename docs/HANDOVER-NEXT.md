# OpenTune — Handover #2: v0.2 Plan

**Date:** 2026-12-29
**Status:** v0.1.0 shipped. Repo public, release live. This document is the plan + state for the next session.
**Do not re-litigate approved decisions. Do not re-download BandLab. Do not commit without explicit ask (Forest's rule).**

---

## 1. What shipped (v0.1.0) — verified facts

| Item | State | Evidence |
|---|---|---|
| GitHub repo | PUBLIC, pushed | https://github.com/NaustudentX18/opentune (3 commits on main, HEAD `ce253a5`) |
| GitHub Release v0.1.0 | Live, APK attached | `app-release.apk`, 2,148,945 bytes, R8-minified, v2-signed |
| Debug APK | Built | `app/build/outputs/apk/debug/app-debug.apk`, SHA-256 `3f76682e…`, REA-verified (package/components/permissions/signature) |
| Unit tests | Pass | `./gradlew test` green (EffectChainTest) |
| Emulator smoke test | APK installs, app launches, all 5 tabs render | Screenshots in `docs/screenshots/` |
| Logo | Custom SVG + PNG mipmaps all densities | `branding/logo.svg` |
| README | Professional, badges, comparison table, screenshots | Live on repo |

### Environment now installed (do not reinstall)
- Android SDK at `~/Android/Sdk`: cmdline-tools, platform android-35, build-tools 35.0.0 + 34.0.0, platform-tools, **emulator 37.3.10**, system-image `android-35;google_apis;x86_64`, AVD `test` (pixel_5, 1080x2340)
- Gradle wrapper 8.10 in-repo; system Gradle at `/tmp/gradle-8.10` (may be gone after reboot — wrapper is the entry point)
- Java 21 via mise (`temurin-21`); builds need `JAVA_HOME` + `ANDROID_HOME` exported
- REA CLI: `~/.local/share/mise/installs/node/26.14.0/bin/rea` (must be on PATH); apktool at `/usr/local/bin/apktool`
- Release keystore: `opentune-release.jks` at repo root, committed, password `opentune` (alias `opentune`) — fine for v0.x, rotate before any store publish
- Emulator headless: `emulator -avd test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot`; boot ~50 s; KVM available (`/dev/kvm`, world-rw)
- Disk is tight: ~21 GB free. Clean `build/` dirs or `/tmp` before big downloads.

## 2. Honest gaps in v0.1.0 (what the next run must fix)

These are real, not stylistic. Order matters.

1. **Screens 2–5 are placeholders.** Mixer/Mastering/Export/Projects show one line of text. The Recorder screen works (permission flow + AudioRecord + WAV save) but only in isolation.
2. **Export buttons are `TODO` onClicks.** `WavExporter` and `M4aExporter` exist but nothing calls them. No MP3 encoder at all (lame or MediaCodec AAC-in-MP4 container is the decision; MP3 needs a library — see §3 decision point).
3. **Effects are never applied in the app.** `TarsosEngine.applyEffects` exists and the DSP primitives are pure/tested, but no UI or call site uses them. The "all effects free" claim is currently engine-level only.
4. **Project save/load is not wired to UI.** `ProjectStore` round-trips JSON, no screen calls it.
5. **Stem export (a headline feature) does not exist yet** — per-track export from the mixer.
6. **No playback.** `isPlaying` is a stub; you can record but not listen back.
7. **M4aExporter is untested on-device.** It was written from API knowledge, never run. MediaCodec code is easy to get wrong (input buffer handling, EOS sequencing). Expect fixes.
8. **Package-name collision check not done** (`app.opentune.studio` on F-Droid/Play) — needed before publish, not before building.
9. **Open questions for Forest (ask before publish, not before building):** F-Droid vs Play vs both? "OpenTune" vs "OpenTune Studio" on listings? Branding final?

## 3. Plan for the next run (ordered, each step verifiable)

### Phase A — Make the app real (no new deps)
- **A1. Playback.** `AudioTrack` playback of recorded takes behind `AudioEngine.play(file)`; play/stop button on Recorder; level meter optional but nice.
  - Verify: record on emulator → play back → audible/waveform confirm.
- **A2. Wire export.** Export screen lists saved takes; WAV export (copy + share intent via `FileProvider`); M4A via `M4aExporter`. Fix M4aExporter on-device as needed.
  - Verify: export M4A on emulator, `adb pull`, `file` says ISO Media / play it.
- **A3. Wire effects.** Mixer screen: per-track effect chain editor (pitch semitones slider, reverb wet, compressor threshold/ratio, limiter ceiling). Apply via `TarsosEngine.applyEffects`, play result.
  - Verify: apply pitch shift ±5 semitones on emulator recording, confirm output differs and plays.
- **A4. Wire project save/load.** Projects screen: list files in app-private dir, save current session, load restores tracks + chains.
  - Verify: save → force-stop → load → tracks present.

### Phase B — Headline feature
- **B1. Stem export.** Mixer renders each track (with its chain) to separate WAV/M4A files; share/export each. This is the BandLab member-gated feature; it must actually work.
  - Verify: 2-track project → 2 stem files, each plays standalone.

### Phase C — Ship v0.2
- **C1.** Tests for new pure logic (effect chain application, project round-trip beyond unit stubs).
- **C2.** `assembleRelease`, REA verify (package/signature/permissions — keep permissions minimal, no INTERNET).
- **C3.** Emulator screenshots refresh, README update, changelog in release notes.
- **C4.** Forest approves commit + tag + GitHub Release v0.2.0 with APK asset.

### Deferred (do not build now)
Native audio engine (Oboe), MP3 encoding (needs dep decision), store publish, AI features, social/collab.

## 4. Decision point for Forest (before Phase B or C)

**MP3 export:** the handover lists MP3 as a v1 goal, but no pure-JVM MP3 encoder ships with TarsosDSP. Options:
- (a) Add a dependency (e.g. `com.github.underline-entropy:lavapipe`-style or `lame` JNI wrapper — adds NDK, contradicts "no NDK" principle), or
- (b) Ship M4A/AAC only for compressed export (Android-native MediaCodec, zero deps, quality comparable) and keep WAV for lossless, or
- (c) Pure-JVM MP3 encoder lib (quality/perf varies).
Recommendation: **(b)** — it honors the no-NDK stack decision and covers "compressed export" honestly. Confirm with Forest.

## 5. Hard constraints (carry forward)

- Never commit/push/publish without explicit ask.
- `audio-core` stays pure Kotlin — no Android imports inside it. Any new engine fits the same interface.
- No ads/accounts/analytics/INTERNET permission. Permissions stay: RECORD_AUDIO (+ legacy storage caps at SDK 28).
- BandLab artifacts in `/home/forest/tmp/competitor-apks/` are read-only evidence.
- One `assembleDebug`/`assembleRelease` at a time (6-core/16 GiB machine).
- minSdk 28 / targetSdk 35 / AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.12 — do not bump without reason.

## 6. Quick-start commands for the next session

```bash
export ANDROID_HOME=~/Android/Sdk
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export PATH="$HOME/.local/share/mise/installs/node/26.14.0/bin:$PATH"  # rea
cd ~/Work/projects/opentune
./gradlew assembleDebug          # build
./gradlew test                   # unit tests
# emulator (if not running):
~/Android/Sdk/emulator/emulator -avd test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot &
~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
rea inspect-android-package ~/Work/projects/opentune/app/build/outputs/apk/debug/app-debug.apk --detail summary --evidence_output /tmp/rea.json
```