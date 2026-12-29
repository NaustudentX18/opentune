# OpenTune — Handover #6: v1.0.0 Live, Next-Session Attack Plan (v1.1)

**Date:** 2026-12-29 (session 2)
**Fresh-chat entry point.** Read this file first, then `docs/ATTACK-PLAN-v1.md` (v1.0 audit + design record) and skim `docs/HANDOVER5.md` (v1.0 receipts detail).

## 0. Live state (verified, do not re-check by guessing)

| Fact | Value |
|---|---|
| Repo | `https://github.com/NaustudentX18/opentune` (public), local `~/Work/projects/opentune` |
| Branch | `opentune-v0.2` == `main` at `520f980` (v1.0.0 code `2416913` + CI fix `5e0ef71` + this handover) |
| Tag / Release | `v1.0.0` tag (at `2416913`), GitHub Release live: https://github.com/NaustudentX18/opentune/releases/tag/v1.0.0 — asset `OpenTune-v1.0.0.apk` (2,608,157 B) |
| Version in `app/build.gradle.kts` | `versionName = "1.0.0"`, `versionCode = 3`, `applicationId = "app.opentune.studio"`, minSdk 28 / target 35 |
| CI | `.github/workflows/android.yml` — **green** on `main` (run 52469258513, ~3.5 min: `test`, `assembleDebug`, `assembleRelease`, release APK artifact). Fixed to use the runner's preinstalled SDK (`/usr/local/lib/android/sdk`); do NOT re-add `android-actions/setup-android@v3` (its `sdkmanager tools` step fails on current images). |
| Tests | 55 JVM unit tests, 0 failures (`DspTest` 29, `EffectChainTest` 8, `RendererTest` 6, `ProjectStoreTest` 4, `StudioSessionTest` 8) |
| Release APK | 2,608,157 B, signed with repo dev key (`opentune-release.jks`), R8 minified, permissions: `RECORD_AUDIO` (+ AndroidX auto `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`), no INTERNET |
| Emulator | AVD `test` (Pixel 5, android-35 x86_64) running as service `emulator` (`proc://emulator`); currently has **release APK** installed + 1 recorded take |
| Subagent model | `modelRoles.task` persisted globally to `xai-oauth/grok-4.7` (SuperGrok; `~/.omp/agent/config.yml`) — fast subagents; parent integrates/builds |
| Screenshots | `docs/screenshots/0{1..5}-*.png` refreshed from emulator (v1.0 UI) |

### Quick-start for the next session

```bash
cd ~/Work/projects/opentune
git status && git log --oneline -4
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export ANDROID_HOME=~/Android/Sdk
./gradlew test                       # expect 55/55 green
./gradlew assembleDebug assembleRelease
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
adb devices                          # emulator-5554 already up; else start AVD `test`
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.opentune.studio/.MainActivity
```

Emulator UI-driving reference (from last session, 1080×2340): bottom nav centers at `(100,2200) Record`, `(320,2200) Mixer`, `(540,2200) Master`, `(760,2200) Export`, `(980,2200) Projects`. Use `adb shell uiautomator dump /sdcard/ui.xml` + `adb shell cat /sdcard/ui.xml | tr '>' '>\n' | grep -o 'text="[^"]*"[^>]*bounds="[^"]*"'` to find button bounds (layout shifts when status banners/exports add content — always re-dump). Share sheets are `com.android.intentresolver`; dismiss with `adb shell input keyevent 4` (one Back returns to the app; a second Back exits). SAF picker: hamburger `Show roots` at `(77,202)` → `Downloads` row `(400,520)`.

---

## 1. What v1.0.0 actually is (already built, tested, shipped)

- **Model/persistence:** `ProjectTrack(id, name, sourceFile, gainDb, pan, muted, solo, chain, imported)`, `MasterSettings` + `MasterPresets`, `Project` JSON **v2** with v1 compat (`ProjectStore`), `StudioSession` observable state with autosave (`files/session.json`), project save/load/rename/delete/new, missing-file reporting.
- **DSP (pure Kotlin, `audio/core/Dsp.kt`):** WSOLA time-stretch, length-preserving pitch shift, Schroeder reverb, attack/release compressor, RBJ peaking EQ, limiter, gain, stereo constant-power mix with mute/solo + master chain, peaks, 16-bit PCM WAV I/O + header helpers.
- **Renderer (`audio/core/Renderer.kt`):** `renderTrack`, `renderMix` (stereo 44.1k, chain + mix + master), `peaks`, `durationMs`.
- **Engine (`audio/engine/AndroidAudioEngine.kt`):** disk-backed streaming record (placeholder header → append → patch sizes; live peak), small-buffer streaming playback with `onComplete` + generation guard.
- **Import (`audio/android/AudioImporter.kt`):** SAF → WAV direct normalize or MediaExtractor/MediaCodec decode → mono 44.1k `import-<ts>.wav`.
- **Export:** `WavExporter`, `M4aExporter` (streaming AAC-LC 192 kbps, stereo-aware).
- **UI:** dark studio theme, `Waveform`/`LevelMeter`/`LabeledSlider`/`StatusBanner`/`EmptyState`, 5 tabs: Recorder (record/import/take ops), Mixer (gain/pan/mute/solo + effect presets + 10 sliders + FX preview + render mix), Mastering (presets + preview), Export (mix/track/stems × WAV/M4A + share), Projects.
- **Release:** signing env/properties overrides, CI, README, screenshots, audit/plan docs.

### Receipts from this session's emulator run (debug APK; see HANDOVER5 §2 for byte-level detail)

Import 2 s WAV via SAF → playable 176 KB WAV; record 1.7 s streaming take → 156 KB valid WAV; Vocal preset persisted in `session.json`; mix → exact 2 s stereo 44.1k WAV; Loud master persisted + preview; mix M4A = valid ISO Media MP4 v2; track WAV export; 7 stems + multi-share; project save (`DemoSong`, 7 tracks + master) / new session / load (0 missing) / rename; take rename (file + JSON) / delete (file gone); cold-start restore (7 takes); **0 FATAL EXCEPTION**. Release APK (R8) install + record/save verified. CI now green after workflow fix.

---

## 2. Audit of v1.0.0 — real gaps the next session must close

Grounded in code (file:line verified this session). These drive the plan below.

### P0 bugs / sharp edges
1. **`currentProjectFile` not restored** after cold start — `StudioSession.restore()` (`session/StudioSession.kt:40-68`) loads name/master/tracks but never the project-file path, so Projects shows "Editing: My Track" without `· project-*.json` and `saveProject` writes a **new** file instead of overwriting. Persist the path (e.g. in autosave meta or an optional field) — `saveProject` overwrite semantics depend on it.
2. **Export history resets on tab switch** — `ExportScreen.kt:52` uses `remember { mutableStateListOf }`; move to app-lifetime/saveable state.
3. **Renaming/deleting a take orphans saved projects** — project JSON stores absolute `sourceFile`; `renameTrack`/`removeTrack` don't update project files; loading shows "missing". Add project relink (rewrite sourceFile in all `files/projects/*.json` on rename, warn/report deletions) + tests. Also offer to save repaired project on load-with-missing.
4. **Empty legacy takes** (44-byte WAVs from v0.2/v0.3) show duration "—" and clutter lists; no purge path.
5. **FileProvider path is `"."`** (`res/xml/file_paths.xml`) — works, but widen-surface; narrow to `files` roots actually shared if possible (note: real takes live in filesDir root as `take-*.wav`/`import-*.wav`; consider moving new takes into `files/takes/` with migration, keeping root scan for legacy).
6. **`M4aExporter` on 0-sample WAV** unguarded (MediaMuxer/encoder with zero input) — check on emulator; throw a clear error or produce a tiny valid file.
7. **CI action deprecation warnings** (Node 20: checkout@v4/setup-java@v4/upload-artifact@v4; setup-java v5 exists) — bump when convenient.
8. **`.github` CI fix commit is after tag v1.0.0** — tag points at `2416913`; keep tag immutable, note it, or cut v1.0.1 if anything user-visible ships.

### P1 capability gaps vs. "better than BandLab" goal
9. **Memory scaling:** `Renderer.renderMix`/`renderTrack`/`peaks` load whole WAVs via `Dsp.readWav` (`audio/core/Dsp.kt:424` reads entire file; `Renderer.kt:26` builds all `MixTrack`s + `FloatArray` accumulator). 10-min stereo projects = hundreds of MB → OOM risk. Needs chunked peaks + bounded-memory mix/render (or documented ceiling + streaming engine path). Long-take M4A streaming already exists.
10. **No editing primitives:** trim, fade in/out, normalize, duplicate, split, track reorder. Everything is "render whole take with chain".
11. **No arrangement/timeline:** tracks are a flat list starting at 0; no clip positions/offsets/multi-clip tracks.
12. **No overdub monitoring / metronome / count-in:** cannot hear existing mix while recording; no BPM click; no count-in. (BandLab's core "record over a beat" loop.)
13. **No undo/redo.**
14. **Playback lacks lifecycle plumbing:** no AudioFocus request/handling, no MediaSession/notification, no pause/resume/seek/position; `AndroidAudioEngine.play` is stop-and-stream only.
15. **Recording lacks background safety:** no foreground service (Android 9+ blocks/limits mic in background; Android 14 requires `FOREGROUND_SERVICE_MICROPHONE` + `foregroundServiceType="microphone"`), no notification, no handling of process death mid-take (temp file orphaned in cacheDir/recording — currently harmless but no cleanup).
16. **Export only to app-private files + share sheet** — no MediaStore save to `Music/OpenTune`/Downloads, no bitrate choice, no project ZIP export/import, no WAV mono/stereo choice for stems/mix.
17. **UI polish:** status is a per-screen banner (not global snackbar); icons lack contentDescriptions (a11y); hardcoded UI strings (no i18n); no tablet/landscape layout; no live recording waveform; no onboarding; dark-only.
18. **Tests:** no instrumentation/Compose UI tests; Android-only classes (`AndroidAudioEngine`, `AudioImporter`, `M4aExporter`) only emulator-smoke-tested; no real device validation yet (biggest unknown).
19. **Legacy/migration:** takes in root vs `files/takes/`; no import of old `projects/session-*.json` name display cleanup needed (works, cosmetic).
20. **`recordLoop(record, temp)` unused `temp` param; `AndroidAudioEngine` tmp dir is `cacheDir/recording`** — minor cleanup.

---

## 3. Next-session attack plan — **v1.1 "Daily-Driver Studio"**

**Goal:** close every P0, add the missing daily-driver workflow (overdub/metronome, trim/fade, undo/redo, device-storage export, background-safe recording + playback notification), make memory bounded for long projects, and ship v1.1.0 with real-device validation receipts.

### 3.1 Sequencing & subagent protocol

- **Phase 0 (one owner, do first):** P0 fixes + open the `ProjectTrack` v3 schema (trim/fade/offset fields, defaulted) so later slices don't collide on the model. Also write contract stubs (signatures only) for new engine/renderer APIs.
- **Phase 1 (parallel slices, disjoint files):** S1–S6 below. Each subagent owns its files exclusively; never run `./gradlew` inside subagents (shared build dir) — parent integrates and builds. Subagents write tests for pure Kotlin slices; parent runs `./gradlew test` + emulator after joining.
- **Phase 2 (sequential, parent):** integrate, full `./gradlew test assembleDebug assembleRelease`, emulator end-to-end smoke, real-device checklist (if device present), README/version/changelog bump to **1.1.0 / code 4**, screenshots, CI green, tag `v1.1.0` + GitHub Release, `docs/HANDOVER7.md`.
- **Optional review pass:** spawn `reviewer`/`security-reviewer` on the integrated diff before tag.
- Subagent model: `task` role = `xai-oauth/grok-4.7` (persisted). Fan out 2–4 independent slices if the provider allows concurrent requests; if a 429 appears, retry serially (Mac provider has concurrency 2; never fan out >1 on `mac/*`). Tell subagents: read `docs/ATTACK-PLAN-v1.md` + this file, no gradle, follow Compose rules (no LazyColumn in verticalScroll, `@OptIn(ExperimentalLayoutApi::class)` for FlowRow, `weight` is not importable, imports complete), IO off main thread, `engine.play(file, onComplete = { ... })` called with named arg, `Compose runtime` state in `StudioSession`.

### 3.2 Slices (file ownership → acceptance)

#### Phase 0 — contract + P0 fixes (owner: one agent or parent)
Files: `session/StudioSession.kt`, `project/ProjectStore.kt`, `project/Project.kt`, `ui/ProjectsScreen.kt`, `ui/ExportScreen.kt`, `export/M4aExporter.kt`, `res/xml/file_paths.xml`, tests in `project/ProjectStoreTest.kt`, `session/StudioSessionTest.kt`.

- **0.1** Persist project-file path across cold start (autosave must round-trip `currentProjectFile`; `saveProject` overwrites the same file after restart). Add test: save → new session instance → restore → `currentProjectFile` restored → second `saveProject` overwrites same path.
- **0.2** Hoist export history (list of `(file, mime)`) into app-lifetime state (e.g. `object ExportHistory` in `session/` or `ui/`) so tab switches keep it; add unit test if it lives in a pure class.
- **0.3** Project relink: on `renameTrack`, rewrite `sourceFile` in every `files/projects/*.json` referencing the old path; on `removeTrack`, leave files but report/offer `loadProject` "save repaired project" (or at least record missing count). Tests with two projects sharing a take.
- **0.4** Legacy empty takes: expose `durationMs == 0`/size 44 detection; UI shows "Empty" and offers a "Remove empty takes" action; tests for detection helper.
- **0.5** `M4aExporter` empty-input guard (`require(dataLen > 0)` with clear message) + test via emulator script or JVM stub.
- **0.6** Bump actions in `.github/workflows/android.yml` (checkout@v5 / setup-java@v5 / upload-artifact@v4+ as available) while keeping CI green.
- **0.7** Extend model **v3** (defaults preserve v2/v1 loads): add to `ProjectTrack`: `trimStartMs: Long = 0`, `trimEndMs: Long = 0` (0 = end), `fadeInMs: Int = 0`, `fadeOutMs: Int = 0`, `offsetMs: Long = 0`. Serialize in ProjectStore v3 (CURRENT_VERSION = 3; loader tolerant as today). Contract update for S1/S5.

#### S1 — Edit primitives (trim / fade / offset / normalize) — agent
Files: `audio/core/Dsp.kt` (helper functions only), `audio/core/Renderer.kt`, `audio/core/EditOps.kt` (new, pure Kotlin), `ui/MixerScreen.kt` (per-track "Edit" section), tests `audio/core/EditOpsTest.kt`, `RendererTest.kt`.
- Contract: `object EditOps { fun trim(samples: ShortArray, channels: Int, startMs: Long, endMs: Long, rate: Int): ShortArray; fun fade(samples, channels, rate, fadeInMs, fadeOutMs): ShortArray; fun normalize(samples, targetPeakDb: Double = -1.0): ShortArray; fun applyTrackEdits(samples, rate, channels, track-params): ShortArray }`.
- `Renderer.renderTrack` and `renderMix` apply trim→fade (per track) before chain; per-track `offsetMs` shifts placement in mix (pad zeros at start). UI: collapsible Edit panel per track (trim start/end % or seconds, fade in/out ms, normalize button that updates chain gain? Prefer non-destructive: store `normalize: Boolean`? Keep v3 minimal: trim/fade/offset; normalize can be an export-time option or an Effect.Gain calculated — document choice in code).
- Acceptance: trim length exact (±1 frame), fade envelope monotonic, offset silences start, renderMix honors all; UI persists values, cold start restores; JSON v2 projects still load; tests green.

#### S2 — Overdub + metronome + count-in — agent
Files: `audio/core/Metronome.kt` (new pure Kotlin), `audio/engine/AndroidAudioEngine.kt`, `ui/RecorderScreen.kt`, tests `audio/core/MetronomeTest.kt`.
- Contract: `object Metronome { fun clicks(bpm: Int, beatsPerBar: Int, bars: Int, rate: Int, accentGain: Float): ShortArray /* generated click track, 10 ms ping at beat positions */ }`; engine gains `fun startOverdub(sampleRate: Int, backingWav: File?)` or UI orchestrates: play existing mix while recording (must test concurrent AudioRecord + AudioTrack on emulator; route playback through `engine.play` + record simultaneously; ensure stopPlayback on stopRecording). Add simple monitoring toggle (warn about feedback on speaker).
- Recorder UI: BPM field/stepper (60–200), bars count-in (0/1/2/4), metronome toggle; when starting recording with count-in: show 4-beat countdown then record; if backing mix exists, offer "Play mix while recording" checkbox. Persist last-used BPM in session/prefs (not critical).
- Acceptance: click track exact beat/hop timing (pure tests), count-in runs before capture, overdub recording saves a new take, playback + record coexist without crash on emulator, 0 FATAL.

#### S3 — Undo / redo — agent
Files: `session/StudioSession.kt`, `session/UndoStack.kt` (new pure class), `ui/MixerScreen.kt`, `ui/ProjectsScreen.kt` (buttons/gestures), tests `session/UndoStackTest.kt`, `StudioSessionTest.kt`.
- Contract: `class UndoStack<T>(maxDepth: Int = 50) { fun push(state: T); fun undo(current: T): T?; fun redo(current: T): T?; val canUndo/canRedo }`; `StudioSession` snapshots project state before mutations (updateTrack, rename, remove, add, setMaster, clear) and exposes `undo()/redo()/canUndo/canRedo`; coalesce rapid slider updates (e.g. `updateTrack(id, coalesceKey = "gain-$id")` or time-based 300 ms window) so one drag = one undo step. Wire to Mixer/Mastering/Projects (small Undo/Redo buttons or top bar in Mixer).
- Acceptance: undo restores gain/chain/rename/delete (file deletion on undo? For delete, keep file in a trash/rename or re-create? Simplest: undo of delete restores track entry and requires keeping the file — change `removeTrack` to move file to `files/trash/` instead of delete until session ends/empty undo stack commit; document & test). Tests cover coalescing + file trash restore.

#### S4 — Export to device storage + bundle + bitrate — agent
Files: `export/MediaStoreSaver.kt` (new, Android), `export/ProjectBundle.kt` (new pure Zip IO), `ui/ExportScreen.kt`, `ui/ProjectsScreen.kt`, `export/M4aExporter.kt` (bitrate param), tests `export/ProjectBundleTest.kt`.
- Contract: `MediaStoreSaver.save(context, file, displayName, mime, subdir = "OpenTune"): Uri` using MediaStore Audio (API 29+) with fallback; `ProjectBundle.export(context/uriOut?, tracks, project, outZip)` / `importZip(zipFile, destDir): ProjectBundleResult(project, tracksRestored, missing)` — ZIP layout `project.json` + `tracks/<filename>` with sourceFile rewritten on import; `M4aExporter.exportStream(input, output, bitrate = 192_000, chunkSamples)`.
- UI: Export screen "Save to device" buttons (Music/OpenTune) + bitrate segmented control (128/192/256) ; Projects screen "Export bundle" (SAF CreateDocument) and "Import bundle" (OpenDocument zip) → new project + tracks.
- Acceptance: bundle round-trip JVM test (zip content, rewritten paths, missing files), MediaStore save verified on emulator (`adb shell content query --uri content://media/external/audio/media --projection _display_name` or ls `/sdcard/Music/OpenTune`), bitrate changes M4A size.

#### S5 — Performance / memory / progress — agent
Files: `audio/core/Dsp.kt` (chunk helpers), `audio/core/Renderer.kt`, `audio/core/Peaks.kt` (new streaming), `ui/MixerScreen.kt`, `ui/ExportScreen.kt`, `ui/Components.kt` (`rememberPeaks`), tests `audio/core/RendererStreamingTest.kt` (JVM, long temp WAV 60 s).
- Contract: `Renderer.peaks(file, buckets)` must stream (read data chunk in blocks with `RandomAccessFile` instead of `Dsp.readWav`); `Renderer.renderMix(inputs, master, output, onProgress: ((Float) -> Unit)? = null, cancel: (() -> Boolean)? = null)` — for bounded memory: either (a) chunked mixdown at block boundaries (effects with state like reverb/compressor need per-track processors or block overlap — complex; document approach) or (b) keep model but add progress + cancellation + memory guard and document max length; simplest safe v1.1: streaming peaks + progress/cancel for render + staged export with progress, and `renderMix` pre-flight check total duration vs heap warning. Choose (b) unless stream processors are clean; tests assert peaks streaming matches old peaks on same WAV and cancel stops.
- Acceptance: peaks no longer reads whole file (verified by code path + test), progress callback monotonic 0..1, cancel leaves no partial final file (temp then rename), UI shows determinate progress, long 60 s test passes quickly.

#### S6 — Lifecycle: AudioFocus, MediaSession/notification, foreground recording — agent (Android-heavy)
Files: `audio/engine/AndroidAudioEngine.kt` (focus + pause/resume state), `playback/PlaybackService.kt` + notification (new; or MediaSessionCompat from `androidx.media` — new dependency decision: `androidx.media:media:1.7.x`), `AndroidManifest.xml` (foreground service + `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS` for API 33+), `MainActivity.kt`, `ui/RecorderScreen.kt` (start/stop service around recording), tests where pure.
- Foreground recording: start `RecordingService` (type `microphone`) while recording so capture continues with screen off; stop on stopRecording; notification with elapsed + Stop action; ask POST_NOTIFICATIONS politely on Android 13+ (optional, service still works with silent notification if denied? FGS notification required; request permission before recording).
- Playback: AudioFocus request (AUDIOFOCUS_GAIN), pause/duck on transient loss, stop on permanent; simple MediaSession with play/pause/stop metadata; notification channel + ongoing notification while playing (optional: skip MediaSession lib and use a plain FGS/notification with action buttons via BroadcastReceiver — decide to avoid new dependency if simple enough; note NDK/Oboe out of scope).
- Acceptance: manifest permissions explainable; emulator: record → home button → wait → return → stop saves take; play shows notification, stop from notification stops audio; audio focus simulated not easy on emulator — at least request/release visible in logcat; `adb shell dumpsys media_session` shows session if used; 0 FATAL; build green with minSdk 28 (guard API 33 permission, API 29 FGS type handling).

#### S7 — Polish & a11y (could fold into S1/S5 or separate light agent)
Files: `ui/Theme.kt`, `ui/Components.kt`, `ui/MainScreen.kt`, `ui/*Screen.kt`, `res/values/strings.xml`.
- Global SnackbarHost in `MainScreen` (screens report via shared channel? simpler: keep StatusBanner but add `contentDescription` on icons + a11y labels on icon-only buttons, touch targets ≥ 48dp, `contentDescription` for nav items); move hardcoded strings to resources (at least nav + main actions); live recording waveform (simple scrolling level history using `engine.recordingPeak`); responsive two-column layout for wider screens via `BoxWithConstraints` where trivial; dark-only stays (document).
- Acceptance: `./gradlew lint`? (not configured) — at least TalkBack-relevant contentDescriptions present, no Compose crashes, screenshots refreshed.

#### Track D — Real-device validation + release (parent, requires Forest's phone)
- Deliverable `docs/DEVICE-TEST-CHECKLIST.md` + receipts in handover: install APK; record 30 s speech (audible playback); import MP3 + M4A + FLAC; 10-min record + M4A export; play through earbuds/speaker; background recording with screen off; share to another app; cold-start resume; measure latency feel.
- Then version `1.1.0` / `versionCode 4`, README changelog, screenshots, commit, push `main` + branch, tag `v1.1.0`, GitHub Release APK, `docs/HANDOVER7.md`.

### 3.3 Suggested parallel wave (if SuperGrok can run 2–4 at once)
1. Wave 0 (single): Phase 0 contract + P0 fixes → parent builds/tests.
2. Wave 1 (parallel, disjoint): **S1** (Edit primitives) · **S2** (Metronome/overdub) · **S3** (Undo stack) · **S4** (Export MediaStore/bundle) — S1/S2/S3 touch different files; S4 touches Export/Projects UI — coordinate UI files: assign ProjectsScreen to S4, MixerScreen to S1+S3? To avoid collision: S1 owns MixerScreen Edit section; S3 owns Undo buttons in MainScreen/Mixer — give MixerScreen **single owner** or have S3 expose API and parent wires buttons. Rule: one file one owner; UI wiring for crossing slices is done by parent at join.
3. Wave 2 (single or parallel): **S5** (Renderer/peaks/progress, owns Renderer/Dsp/Components) · **S6** (Engine/manifest/service — owns engine/manifest/MainActivity) · **S7** (a11y/strings — owns Theme/Components/MainScreen; coordinate Components with S5).
4. Join: parent runs full test + build + emulator smoke + device checklist; review; docs + release.

### 3.4 Definition of done for v1.1.0
- All P0 items fixed with tests; new unit tests for EditOps, Metronome, UndoStack, ProjectBundle, streaming peaks, v3 schema (expect ~85+ tests total).
- `./gradlew test assembleDebug assembleRelease` green; CI green on `main`.
- Emulator smoke covering every new flow with logcat 0 FATAL; screenshots refreshed.
- Real-device checklist filled (or explicitly marked blocked awaiting device).
- README/changelog updated, version 1.1.0/code 4, tag + GitHub Release + APK, handover #7 written.

---

## 4. Open decisions for Forest (ask before/at release, not before building)
1. **v1.1 scope cut:** ship S1–S4 + S5 streaming peaks only, or hold release for S6 (foreground service/media session)? Recommended: ship everything in v1.1.0 if device validation passes; S6 is the riskiest Android-policy area — keep a feature-flag/fallback if notification permission denied.
2. **Undo of deleted takes:** trash-dir restore vs irreversible delete with confirm (recommended: trash until undo history expires/app restart, purge on next save).
3. **Store target** (Play vs F-Droid vs GitHub-only) and listing name; package collision check `app.opentune.studio` still not done.
4. **Signing key rotation** before store publish (dev key in repo now; env/properties override documented).
5. **Dependency approval:** `androidx.media` (MediaSessionCompat) + `MediaStore`/FGS are platform APIs — decide if adding `androidx.media` is acceptable or implement plain notification + BroadcastReceiver only.
6. **MP3** stays out (M4A/AAC only) unless overridden.
7. **Tag v1.0.0** remains at `2416913` (CI fix `5e0ef71` is after it); cut v1.0.1 only if you want the tag to include the CI workflow fix.

## 5. Reference map
- `docs/ATTACK-PLAN-v1.md` — v1.0 audit (D1–D7, E1–E7, P1–P7, U1–U10), contracts, DSP/engine design notes.
- `docs/HANDOVER5.md` — v1.0 receipts, gotchas (AudioRecord ByteBuffer, placeholder truncation, `updateMaster`), environment.
- `docs/HANDOVER6.md` — this file.
- Code layout: `app/src/main/java/app/opentune/studio/{App.kt, MainActivity.kt, audio/core/{Effect,AudioEngine,Dsp,Renderer}.kt, audio/engine/AndroidAudioEngine.kt, audio/android/AudioImporter.kt, export/{WavExporter,M4aExporter}.kt, project/{Project,ProjectStore}.kt, session/StudioSession.kt, ui/{Theme,Components,MainScreen,RecorderScreen,MixerScreen,MasteringScreen,ExportScreen,ProjectsScreen,ShareUtils}.kt}`; tests mirror `audio/core`, `project`, `session`.
- Emulator gotchas: `AudioRecord.read(ByteBuffer)` unsupported → `read(ShortArray)`; `FileOutputStream` truncates a pre-written WAV placeholder → write header through the same stream; `StudioSession.master` setter clashes with `fun setMaster` → mutator is `updateMaster`; Compose: no LazyColumn in verticalScroll, `@OptIn(ExperimentalLayoutApi::class)` for FlowRow, no import of `layout.weight`, named arg for `engine.play(file, onComplete = ...)`; `Image`-free screenshots via `adb exec-out screencap -p` when refreshing docs/screenshots.
