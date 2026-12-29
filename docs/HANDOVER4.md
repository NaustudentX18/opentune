# OpenTune — Handover #4: v0.3 Complete, Pushed

**Date:** 2026-12-29
**Status:** v0.3 work committed at `a37212f` on branch `opentune-v0.2` and **pushed** to `origin`. v0.2.0 (`e8639e5`) is also pushed. Nothing is tagged or released — that awaits Forest.
**Do not re-litigate approved decisions (M4A-only export, Apache-2.0, no MP3 deps). Do not commit/push/tag without explicit ask.**

---

## 1. What shipped this session (v0.3) — verified facts

All committed in `a37212f` (8 files, +407/−24). Verified before commit:

| Item | State | Evidence |
|---|---|---|
| Item 2: session persistence | Done | `SessionState.persistSelection(context)` in App.kt; wired into every selection site (Recorder Stop & Save/Select, Mixer Select/Delete/Rename, Projects Load); `scanExisting` filters `it.isFile` and reports missing count; Delete take + Delete project buttons |
| Item 4: export robustness | Done | `M4aExporter.exportStream` + private `exportPcmStream` via `PcmSource` interface + `RandomAccessFile` — whole PCM never in memory; `export()` delegates to `exportStream`; `TarsosEngine.writeWav` chunked at 64K samples; header-only helpers `wavDataOffset/wavSampleRate/wavDataLength` (chunk-walk, no full read) |
| Item 3: golden DSP tests | Done | `DspGoldenTest.kt` — 7 tests. **Caught 2 real bugs, now fixed in `TarsosEngine.kt`:** (1) compressor compared sample-unit envelope against 0..1 threshold — fixed to `thresholdLin = 10^(dB/20) * 32767.0` with ratio-1-transparent gain law; (2) limiter used full-scale 32767.0, clipping −32768 — fixed to `* 32768.0` |
| Item 5: UI polish | Done | ExportScreen `LinearProgressIndicator` while busy; MixerScreen take rows fixed (see Key Decisions) |
| Tests | Green | `./gradlew test` → **13/13** (EffectChainTest 6, DspGoldenTest 7), 0 failures |
| Builds | Green | `assembleDebug` + `assembleRelease` green |
| Emulator smoke | Done | App launches, 0 FATAL; cold-start recovery shows takes; **Delete take verified** (file removed from disk); **Rename verified end-to-end** (`ok=true`, file on disk changed) |

### The Rename mystery (root cause, for future reference)
Rename confirm taps did nothing for a long debugging cycle. **Root cause: the soft keyboard covers the dialog's confirm button — taps hit the dialog scrim and dismiss it** (`onDismissRequest`). Not an app bug. With the keyboard dismissed (KEYCODE_BACK before tapping confirm), rename fires and the file renames on disk. The dialog itself renders correctly (name prefilled, Cancel/Rename buttons).

## 2. Key decisions made this session

1. **MixerScreen button row uses `FlowRow` + name on its own line**: the original `Row` with `Text(weight(1f))` + 4 buttons over-constrained — Rename rendered as a stretched empty pill (374px tall vs 110px siblings) and the take name was invisible. Fix: name as standalone `Text(maxLines=1, overflow=Ellipsis)`, buttons in `FlowRow(horizontalArrangement=spacedBy(8.dp), verticalArrangement=spacedBy(8.dp))`. `FlowRow` is experimental → `@OptIn(ExperimentalLayoutApi::class)` on `MixerScreen` + `import androidx.compose.foundation.layout.ExperimentalLayoutApi`.
2. **Streaming export over in-memory PCM**: avoids OOM on multi-minute takes; `exportPcm(List<Short>)` kept for the stems path, both funnel into `encodeWithSource`.
3. **Compressor/limiter fixes pinned by golden tests** rather than left as silent behavior changes.
4. **Compose rule (re-confirmed)**: never nest a LazyColumn in a scroll modifier.

## 3. Environment (unchanged, do not reinstall)

- Android SDK `~/Android/Sdk` (platform android-35, build-tools 35.0.0/34.0.0, platform-tools, emulator 37.3.10), AVD `test` (pixel_5, android-35 google_apis x86_664 x86_64).
- Builds need `export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))` and `export ANDROID_HOME=~/Android/Sdk`.
- Gradle Kotlin daemon prints benign RMI/"Daemon compilation failed: null" errors and falls back — ignore.
- Disk tight (~15 GB free). Clean build dirs before big downloads.
- Emulator as supervised service `emulator` (`proc://emulator`); its `crashpad_handler` child exits when the emulator stops — no cleanup needed.
- Nav bar centers: Recorder ~x99, Mixer ~x320, Mastering ~x540, Export ~x761, Projects ~x981, all y≈2164.
- REA CLI: `~/.local/share/mise/installs/node/26.14.0/bin` on PATH.

## 4. Full roadmap — everything left, in order

Each item is independently shippable. **Do not start an item without Forest's go; do not commit/push/tag without explicit ask.**

### Priority 1 — Real-device audio verification (biggest unverified surface)
- Install on a physical device: mic input (real audio, not emulator silence), playback latency, M4A encode of a long take (minutes, not 44 bytes), stems of a real mix.
- Everything currently verified is emulator-only. Real-device audio is the single biggest unverified surface.

### Priority 2 — Release hygiene (HANDOVER3 §4 item 6, not started)
- Rotate keystore before store publish (current `opentune-release.jks` with password `opentune` is fine for v0.x but not for store).
- Add CI (GitHub Actions) running `test` + `assembleRelease` on push.
- F-Droid metadata if chosen; package collision check `app.opentune.studio` on F-Droid/Play not done.

### Priority 3 — Publish sequence (awaits Forest)
- Commit → tag `v0.3` → GitHub Release with APK asset. Branch `opentune-v0.2` is pushed; main merge + tag + release are Forest's call.

### Priority 4 — Session persistence hardening (partial)
- DataStore for last-open-session (currently SharedPreferences `last_selection` works but DataStore is the modern path).
- Handle take deleted via system file manager but still listed in JSON projects (Load filters `it.isFile` + reports missing count — could go further with a repair/refresh path).

### Priority 5 — Export robustness edge cases
- Long files (10 min+) streaming is implemented but untested at that scale.
- Near-empty PCM (44 bytes) handled; empty input not explicitly tested.

### Priority 6 — UI polish remainder
- Error toasts for failures (Delete/Rename have status text; some failure paths are silent).
- Progress indicators on long applies ("Apply to track" has no progress indicator).

### Priority 7 — Effects correctness
- Pitch shift/reverb/compressor applied in place but never A/B'd against reference output beyond the golden compressor/limiter tests. Pitch and reverb have no golden tests yet.

## 5. Quick-start for the next session

```bash
cd ~/Work/projects/opentune
git branch --show-current            # opentune-v0.2, HEAD a37212f
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export ANDROID_HOME=~/Android/Sdk
./gradlew test                       # expect 13/13 green
./gradlew assembleDebug              # expect green
# Emulator (if needed):
~/Android/Sdk/emulator/emulator -avd test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot &
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.opentune.studio/.MainActivity
```

## 6. Open decision points (Forest, before publish)

1. **MP3 export**: recommendation **(b) M4A/AAC only, no MP3 deps**. Confirm or override.
2. **Store target**: F-Droid vs Play.
3. **Listing name**: "OpenTune" vs "OpenTune Studio".
4. **Publish sequence**: commit → tag `v0.3` → GitHub Release with APK asset. Awaits explicit go.
5. Package collision check `app.opentune.studio` on F-Droid/Play not done.