# OpenTune — Handover #7: v1.1.0 Implemented, Verified on Emulator (Uncommitted)

**Date:** 2026-12-29 (session 3)
**Fresh-chat entry point.** Read this first, then `docs/HANDOVER6.md` (v1.0 state + v1.1 audit/plan) and `docs/DEVICE-TEST-CHECKLIST.md`.

## 0. Live state

| Fact | Value |
|---|---|
| Repo | `~/Work/projects/opentune` (public: https://github.com/NaustudentX18/opentune) |
| Branch / HEAD | `opentune-v0.2` at `b476260` (v1.0.0 line) — **v1.1.0 work is in the working tree, NOT committed** |
| Version | `app/build.gradle.kts`: `versionName = "1.1.0"`, `versionCode = 4`, `applicationId = "app.opentune.studio"`, minSdk 28 / target 35 |
| Tests | **109/109 JVM tests green** (see §2 table) |
| Builds | `./gradlew test assembleDebug assembleRelease` → **BUILD SUCCESSFUL** after last edit |
| Release APK | `app/build/outputs/apk/release/app-release.apk`, **2,691,617 B**, sha256 `f0b3c4ce0e784d81dcb2ed0c2aeb2a2f4da713f74e839b102749bbed88f39760`, R8 minified, signed with repo dev key |
| Permissions | `RECORD_AUDIO`, `WRITE_EXTERNAL_STORAGE` (maxSdk 28), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `WAKE_LOCK`; still **no INTERNET** |
| Emulator | AVD `test` (Pixel 5, API 35 x86_64), emulator-5554; **release APK 1.1.0 installed** (2 takes), debug APK was used for full smoke |
| CI | `.github/workflows/android.yml` bumped to `actions/checkout@v5`, `actions/setup-java@v5` (not yet pushed/running) |
| Commits/tags | **None.** Do not commit/push/tag/release without Forest's explicit ask. |

### Quick-start

```bash
cd ~/Work/projects/opentune
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export ANDROID_HOME=~/Android/Sdk
./gradlew test assembleDebug assembleRelease     # 109 tests + both APKs, ~2 min
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
adb devices                                       # emulator-5554 running; AVD `test`
adb install -r app/build/outputs/apk/debug/app-debug.apk   # note: debug/release keys differ -> uninstall first
adb shell am start -n app.opentune.studio/.MainActivity
```

Emulator UI coords (1080×2340): nav centers `(100,2200) Record`, `(320,2200) Mixer`, `(540,2200) Master`, `(760,2200) Export`, `(980,2200) Projects`. Use `adb shell uiautomator dump /sdcard/ui.xml` + grep for `text="…"` bounds; **notification shade dumps fail while a chronometer is running** ("could not get idle state") — use `adb exec-out screencap -p` + tap by image coords.

---

## 1. What shipped in v1.1.0 ("Daily-Driver Studio")

Executed as Phase 0 (parent) + 3 waves of subagents (Slice1Edits, Slice2Overdub, Slice3Undo, Slice4Export, Slice5Perf, Slice6Lifecycle, Slice7Polish + parent integration).

### P0 fixes (Phase 0, parent)
- **currentProjectFile persists across cold start** (`Project.projectFile`, JSON autosave round-trip; dropped if the file was deleted). Tested.
- **Export history hoisted** into `session/ExportHistory.kt` (app-lifetime, newest-first, cap 20) — survives tab switches.
- **Project relink**: `ProjectStore.relinkSource` rewrites `sourceFile` in all saved project JSONs when a take is renamed; tested with two projects sharing a take.
- **Legacy empty takes**: `StudioSession.isEmptyTake` / `emptyTakeIds` / `removeEmptyTakes`; Recorder shows "Empty" and a "Remove N empty takes" button.
- **M4aExporter empty-input guard** (`require(dataLen > 0)`).
- **CI action bumps** (checkout@v5, setup-java@v5).
- **Model v3 contract**: `ProjectTrack` gains `trimStartMs, trimEndMs, fadeInMs, fadeOutMs, offsetMs, normalize` (all defaults = v2 behavior); `MixInput` mirrors them; `ProjectTrack.toMixInput()`; `Project.CURRENT_VERSION = 3`; v1/v2 load with defaults.

### S1 — Edit primitives
- `audio/core/EditOps.kt`: `trim`, `fade`, `normalize` (target −1 dBFS), `applyTrackEdits` (trim → fade → normalize), frame-exact, mono/stereo.
- `Dsp.MixTrack.offsetMs` + padding in `Dsp.mix` (offset 0 bit-identical).
- `Renderer.renderTrack`/`renderMix` apply edits before the chain; offset honored in mix.
- Mixer per-track **Edit** panel: trim start/end (seconds), fade in/out (ms), normalize chip. Play FX renders through edits.

### S2 — Metronome, count-in, overdub
- `audio/core/Metronome.kt`: `beatIntervalMs`, `clickCount`, `clicks`, `clickTrackWav` (10 ms decaying ping; 1500 Hz accent full-scale on beat 1, 1000 Hz half-scale otherwise).
- Recorder UI: BPM 60–200 stepper, count-in Off/1/2/4, Metronome chip, "Play mix while recording" chip; count-in status + remaining time; cancel during count-in; abort restores state.
- Overdub: renders current mix to cache, starts capture + backing playback; click either loops a 1-bar WAV via `engine.play` or rides `engine.startClickLoop` (second AudioTrack voice) when a mix is playing.
- `AudioEngine.startClickLoop/stopClickLoop` (default no-ops), `AndroidAudioEngine` second voice thread; play/stop lock around AudioTrack publication.

### S3 — Undo / redo
- `session/UndoStack.kt` (generic, maxDepth 50).
- `StudioSession`: snapshot before `updateTrack`, `updateMaster`, `addTake`, `removeTrack`, `renameTrack`, `clearSession`, `removeEmptyTakes`; `undo()/redo()/canUndo/canRedo` (Compose-observable); 400 ms coalescing via `coalesceKey` param (injectable `nowMs` clock for tests); `removeTrack` moves files into `filesDir/trash/<id>__<name>`; `applySnapshot` renames files back / restores from trash / re-trash on redo; `restore()` and `loadProject()` purge trash and clear history.
- Mixer + Mastering header **Undo/Redo** buttons; all sliders pass coalesce keys (Mixer keys `gain-<id>` … `eqTreble-<id>`; Mastering `master-*`).

### S4 — Export to device + bundle + bitrate
- `M4aExporter.exportStream(..., bitrate = 192_000)` (128/192/256 kbps chips in ExportScreen).
- `export/MediaStoreSaver.kt`: API 29+ inserts into `MediaStore.Audio` under `Music/OpenTune` with `IS_PENDING`; API 28 falls back to public Music + media scan (needs `WRITE_EXTERNAL_STORAGE`, maxSdkVersion 28).
- ExportScreen: Save Mix WAV / Save Mix M4A / Save Selected Track M4A / Save Stems buttons.
- `export/ProjectBundle.kt`: ZIP with `project.json` + `tracks/<basename>`; shared sources deduped; missing counted; import rewrites paths, drops missing, guards zip-slip.
- ProjectsScreen: **Export bundle** (SAF CreateDocument, `<name>-bundle.zip`), **Import bundle** (SAF OpenDocument → `files/imports/bundle-<ts>/` → saved as new project + loaded); **Save repaired project** button after load with missing files.

### S5 — Streaming peaks + render progress/cancel
- `audio/core/Peaks.kt`: block-streaming peak envelope (64K frames via `RandomAccessFile`), matches `Dsp.peaks` bucket math.
- `Renderer.renderMix(..., onProgress, cancel)` staged progress 0..1, `Renderer.CancelledException`, atomic `.part` publish (temp deleted on cancel/failure), `Renderer.estimatedMixBytes` + large-mix warning banner. `renderTrack` also takes optional progress/cancel.
- `Dsp.mix(..., onProgress, cancel)` optional params.
- Mixer "Render mix" + Export flows: determinate progress bar + percent + Cancel button; cancelled runs leave no files.

### S6 — Lifecycle
- Audio focus in `AndroidAudioEngine` (AUDIOFOCUS_GAIN on play; LOSS/LOSS_TRANSIENT → stop; CAN_DUCK → 0.2 volume, restored on GAIN; logs tag `OpenTuneAudioFocus`).
- `playback/PlaybackService.kt` (FGS `mediaPlayback`, channel `opentune_playback`, ongoing notification title = file name, Stop action `PLAYBACK_STOP`).
- `playback/RecordingService.kt` (FGS `microphone`, channel `opentune_recording`, chronometer + partial wake lock, Stop action `RECORD_STOP`) + `playback/RecordingController.kt` (`stopAndSave`, single-save guard, `savedSeq`/`lastSavedName` for UI polling).
- `AudioEngine.play(file, foreground = true, onComplete)` — Recorder count-in/click/backing pass `foreground = false` so no playback notification/audio-focus takeover during recording.
- RecorderScreen polls `engine.isRecording`/`savedSeq` so a notification-stop reflects in the UI without double-saving; POST_NOTIFICATIONS requested on API 33+ (MainActivity + before first capture), denial does not block capture.
- Manifest services + permissions; `App.engine()` passes `applicationContext`.

### S7 — Polish / a11y
- `Waveform` contentDescription param; `LevelMeter` progressBarRangeInfo + description; `StatusBanner` liveRegion; `LabeledSlider` stateDescription; nav icon descriptions; Recorder live scrolling recording waveform (60-bucket history of `recordingPeak`).
- `res/values/strings.xml`: `cd_waveform`, `cd_level_meter`, `cd_recording_waveform`.

---

## 2. Verification receipts (after last code edit)

### Tests — 109/109 green
| Suite | Tests |
|---|---|
| DspTest | 29 |
| EditOpsTest | 10 |
| EffectChainTest | 8 |
| MetronomeTest | 6 |
| RendererStreamingTest | 10 |
| RendererTest | 8 |
| ProjectBundleTest | 5 |
| ProjectStoreTest | 6 |
| ExportHistoryTest | 2 |
| StudioSessionTest | 20 |
| UndoStackTest | 5 |

### Builds
`./gradlew test assembleDebug assembleRelease` → **BUILD SUCCESSFUL** (after the engine race fix; last code edit). Debug APK 56,979,091 B; release APK 2,691,617 B, versionCode 4 / versionName 1.1.0, `aapt dump badging` permissions as §0.

### Emulator end-to-end smoke (debug APK; 0 FATAL after fix)
- **Count-in + metronome record**: 1-bar count-in shows `Count-in… 0:00.7 left`, then records; Stop & Save → `take-1798531423616.wav` 2,721,708 B (~30.8 s valid mono 44.1k); `1 takes`.
- **Background recording**: record → Home → 3 s → return → still recording; `dumpsys activity services` shows `RecordingService isForeground=true types=0x80 (microphone)`; notification `opentune_recording` present; Stop & Save → saved. **Notification Stop action** (expanded shade, screenshot-verified): recording stops, take saved (2,275,372 B, session 3 tracks), service+notification gone, app UI shows updated count.
- **Overdub**: Play mix while recording ON + metronome ON + count-in 1 → capture starts after count-in, backing mix plays; Stop & Save → new take, `3 takes`; **no** playback notification during recording (`channel=opentune_playback` count 0); 0 FATAL.
- **Playback notification**: play take → notification title `take-…wav`, "Playing", Stop action; `OpenTuneAudioFocus: request result=1`; Stop from notification → notification gone, `OpenTuneAudioFocus: abandon`.
- **Edit + undo/redo**: Mixer Edit panel shows Trim start/End, Fade in/out, Normalize; normalize chip → `session.json` `"normalize": true`; Undo → false; Redo → true. Delete take → file moved to `files/trash/<id>__<name>` and `1 takes`; Undo → file restored to `files/` and `2 takes`, Redo enabled.
- **Render mix**: progress/cancel UI wired; Render mix produced `renders/mix-*.wav` 5,443,372 B (30.86 s stereo 44.1k), status `Mix rendered: …`, Share WAV button.
- **Mastering**: Loud preset → `session.json` master `{compThresholdDb:-16, compRatio:4, limiterCeilingDb:-0.5, eqBass:1.5, eqMid:1, eqTreble:1.5, outputGainDb:3}`; Undo → defaults; Redo → Loud.
- **Export**: bitrate chips 128/192/256 update all M4A button labels + "M4A uses N kbps" text; Export Mix WAV → share sheet (`intentresolver`) + file in `files/exports/`; **Recent exports** persists across tab switch. **Save Mix WAV** → MediaStore `mix-1798531742510.wav` 5,443,372 B `Music/OpenTune/`; **Save Mix M4A at 256 kbps** → `mix-1798531759149.m4a` 996,453 B in `Music/OpenTune/` (content query confirmed both rows). Export Track WAV → `take-1798532022512-*.wav` via `.part` path + share sheet.
- **Projects**: Save project `My Song` (3 tracks) → `projects/project-1798531855381.json`, header `Editing: My Song · project-….json`; **cold start** (force-stop + relaunch) restores the same bound project file. **Export bundle** via SAF CreateDocument → `Downloads/My Song-bundle.zip` (8,206 B; contains `project.json` + 3 `tracks/*.wav`), status `Bundle exported (3 tracks, 0 missing)`. **Import bundle** via SAF OpenDocument → `files/projects/project-1798531901016.json`, loaded 3 tracks 0 missing. **Missing file**: deleted one take from disk, Load older project → `Loaded: My Song (2 tracks, 1 missing)` + `Save repaired project` button → project JSON rewritten to 2 tracks. **Empty take**: injected 44-byte `take-*.wav`, cold start → row shows `Empty` + `Remove 1 empty takes` → `Removed 1 empty take`, file gone, session 2 tracks.
- **Release APK 1.1.0 (final build)**: installed, recorded + saved take (`1 takes`, `0:02`), 0 FATAL.
- **Screenshots** refreshed from emulator: `docs/screenshots/01-recorder.png` … `05-projects.png` (v1.1 UI: BPM/count-in/metronome, Undo/Redo, Edit panel, bitrate).

### Real bug found & fixed during smoke
**Overdub Stop & Save crashed the app** (`FATAL EXCEPTION: opentune-play`, `IllegalStateException: stop() called on uninitialized AudioTrack` at `AndroidAudioEngine.playLoop`). Root cause: double ownership of the `AudioTrack` — `stopPlayback()` released the track on the caller thread while `playLoop`'s `finally` also called `stop()/release()` (and one inlined-finally copy had no catch handler in the compiled bytecode). Fix: generation-owned release — `playLoop`/`clickLoop` only touch/release the track when `playGeneration`/`clickGeneration` still matches; stopper releases after bumping generation; `releaseTrack` wraps each call in `runCatching`; body catches `Exception`. Re-smoked overdub twice: no crash, takes saved (see receipts above).

---

## 3. Gotchas for next session
- **Debug vs release signatures differ** (`opentune-release.jks` vs debug key): `adb install -r` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; uninstall first (or use the matching key).
- **Notification shade UI dumps hang** while a chronometer notification is active (`uiautomator dump` → "could not get idle state"); use `screencap` + coordinate tap.
- **Non-exported services** can't be driven with `adb shell am startservice -n …` from shell (`Requires permission not exported`) — drive Stop via the notification UI or inside the app.
- **Compose**: `rememberSaveable` state resets when switching nav tabs (screens leave composition) — bitrate selection returns to default 192 after a tab switch (acceptable; only ExportHistory is app-lifetime).
- `renderMix` / `renderTrack` normalize applies before the constant-power pan: center pan = ×0.7071 per channel (test expectations must account for it).
- Kotlin compiled `finally` with inlined early-return copies had an uncaught `AudioTrack.stop` — keep AudioTrack access single-owner under `lock`.
- Gradle Kotlin daemon still prints benign `e: Daemon compilation failed: null`.

---

## 4. Open decisions (Forest — before commit/tag/release)
1. **Commit/push/tag/release v1.1.0** — everything is uncommitted in the working tree on `opentune-v0.2`. Needs explicit go: commit → push branch (and fast-forward `main`?) → tag `v1.1.0` → GitHub Release with `app-release.apk` (2,691,617 B).
2. **Real-device validation** — `docs/DEVICE-TEST-CHECKLIST.md` is written but **not run** (no physical device attached this session). Biggest unverified surface remains real mic audio, playback latency, screen-off recording on real OEM battery policy, SAF + MediaStore on OEM, real AUDIOFOCUS events.
3. **Store target / signing key rotation** — unchanged from v1.0 (Play vs F-Droid vs GitHub-only; dev key committed; package collision check `app.opentune.studio` still not done).
4. **MP3** — still out (M4A/AAC only).
5. **Undo of clearSession** restores tracks but not `currentProjectFile` (snapshot excludes it) — documented; decide if that should change.
6. **Trash dir** is purged on cold start and on `loadProject` (undo history does not survive restart) — as designed in HANDOVER6 §4.2.

---

## 5. Next ideas (v1.2 candidates)
- Timeline/arrangement with clip positions, split, duplicate, track reorder, multi-select.
- Bounded-memory streaming mix render (currently mix accumulates in RAM; peaks stream and pre-flight warning exists). Process tracks block-by-block to support very long projects.
- Waveform seek/scrub, playback position/seek/pause; MediaSession integration (play/pause from lockscreen/earbuds).
- Automation lanes, per-take gain envelope, effects A/B and golden tests for pitch/reverb.
- Fade shapes, normalize target choice, stereo track export.
- Instrumentation/Compose UI tests; TalkBack manual pass.
- Real-device audio benchmark + latency tuning (Oboe/AAudio behind `AudioEngine` boundary).

## 6. Reference map
- `docs/HANDOVER6.md` — v1.0 state + v1.1 attack plan (slices S1–S7 spec).
- `docs/ATTACK-PLAN-v1.md` — v1.0 audit/design.
- `docs/HANDOVER5.md` — v1.0 receipts/gotchas.
- `docs/DEVICE-TEST-CHECKLIST.md` — physical-device validation checklist.
- Code layout: `audio/core/{Effect,AudioEngine,Dsp,EditOps,Metronome,Peaks,Renderer}.kt`, `audio/engine/AndroidAudioEngine.kt`, `audio/android/AudioImporter.kt`, `export/{WavExporter,M4aExporter,MediaStoreSaver,ProjectBundle}.kt`, `playback/{PlaybackService,RecordingService,RecordingController}.kt`, `project/{Project,ProjectStore}.kt`, `session/{StudioSession,UndoStack,ExportHistory}.kt`, `ui/{Theme,Components,MainScreen,RecorderScreen,MixerScreen,MasteringScreen,ExportScreen,ProjectsScreen,ShareUtils}.kt`.
