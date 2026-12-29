# OpenTune — Handover #3: v0.2.0 Shipped

**Date:** 2026-12-29
**Status:** v0.2.0 built, verified on emulator, committed. Not yet pushed/tagged/released (awaits Forest).
**Do not re-litigate approved decisions. Do not re-download BandLab. Do not commit/push without explicit ask (Forest's rule).**

---

## 1. What shipped (v0.2.0) — verified facts

Everything below was verified this session, not assumed:

| Item | State | Evidence |
|---|---|---|
| Branch | `opentune-v0.2` off main (`e3e7279`) | `git branch --show-current` |
| Build | `assembleDebug` + `assembleRelease` green | gradle |
| Tests | 6/6 green (4 baseline + 2 new project round-trips) | `./gradlew test` |
| Release APK | 2,329,785 bytes, REA-verified | package `app.opentune.studio`, 0.2.0 (code 2), minSdk 28/target 35, permissions RECORD_AUDIO + legacy storage caps, FileProvider, no INTERNET; evidence `/tmp/rea-v02d.json` |
| Emulator flows | All pass | see §2 |
| Screenshots | 5 real emulator screenshots | `docs/screenshots/0*.png`, old placeholders deleted |
| README | Updated | real screenshots, M4A (not MP3), v0.2.0 changelog section |

### v0.2 feature set (all wired end-to-end, not stubs)
- **A1 Playback**: `AudioEngine.play/stopPlayback`; `TarsosEngine` AudioTrack impl (USAGE_MEDIA/CONTENT_TYPE_MUSIC, MODE_STREAM, chunked writes). Verified: AudioFlinger createTrack in logcat.
- **A2 Export**: `M4aExporter` rewritten with correct MediaCodec flow (bounded chunking, EOS sequencing, `INFO_OUTPUT_FORMAT_CHANGED` handling, try/finally release). `ExportScreen` real WAV/M4A buttons, FileProvider sharing (`app/src/main/res/xml/file_paths.xml`, provider authority `app.opentune.studio.fileprovider`). Verified: exported M4A is valid ISO Media MP4 v2, 3,232 bytes.
- **A3 Effects**: `EffectChainEditor` composable (pitch ±12 st, reverb wet/decay, compressor threshold/ratio, limiter ceiling); "Apply to track" applies chain in place (`TarsosEngine.applyEffectsTo` read→apply→write-back). `MasteringScreen` rewritten.
- **A4 Projects**: `ProjectStore.save` → `files/projects/session-*.json`; Projects screen lists + loads. Verified: save → "Loaded: session (1 tracks)".
- **B1 Stems**: `exportStems` copies each take + encodes per-stem M4A → `files/stems/`. Verified: 3 takes → 6 valid files (WAV RIFF/PCM + M4A ISO Media each).
- **Cold-start recovery**: `SessionState.scanExisting(context)` called from `MainActivity.onCreate` — scans `filesDir` for `take-*.wav`. Verified: force-stop → relaunch → Mixer shows takes.
- **C1 Tests**: `EffectChainTest` +2 round-trip tests. Required `testImplementation("org.json:json:20231013")` — without it org.json is not mocked and tests fail with "Method put in org.json.JSONObject not mocked".

### Bugs fixed this session (all verified gone)
1. **LazyColumn inside `Column(Modifier.verticalScroll())` crash** — Mixer/Projects screens crashed with `IllegalStateException: … infinity maximum height constraints`. Fixed: plain `Column` + `forEach` in both screens. (Compose rule: never nest a lazy list in a scroll modifier.)
2. **MediaCodec `getBufferAndFormat` invalid operation** — old code called `codec.getOutputFormat(0)` before `start()`; correct pattern is `codec.getOutputFormat()` (no arg) after `INFO_OUTPUT_FORMAT_CHANGED`. Export M4A now works.
3. **Cold-start SessionState gap** — takes existed on disk but UI showed "No takes yet" after process restart. Fixed with `scanExisting`.
4. Minor: `CardDefaults` import missing in MixerScreen (caught by build).

### Environment (do not reinstall)
- Android SDK `~/Android/Sdk` (platform android-35, build-tools 35.0.0/34.0.0, platform-tools, emulator 37.3.10), AVD `test` (pixel_5, android-35 google_apis x86_64).
- Builds need `export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))` and `export ANDROID_HOME=~/Android/Sdk`.
- Gradle Kotlin daemon prints benign RMI/"Daemon compilation failed: null" errors and falls back — ignore.
- `java.io.IOException: Function not implemented` from gradle is transient — retry once, then `./gradlew --stop`.
- REA CLI: `~/.local/share/mise/installs/node/26.14.0/bin` on PATH. `rea inspect-android-package <apk> --detail summary --evidence_output <json>`.
- Release keystore `opentune-release.jks` repo root, password `opentune`, alias `opentune` — committed, fine for v0.x.
- Emulator quirks: System UI "isn't responding" dialog appears early after boot (tap Wait / press Enter to dismiss). Emulator mic captures silence → recorded WAVs are 44 bytes header-only (valid RIFF/PCM; M4A encode of them works, produces ~3 KB MP4). Nav bar centers: Recorder ~x99, Mixer ~x320, Mastering ~x540, Export ~x761, Projects ~x981, all y≈2164.
- Disk tight (~16 GB free). Clean build dirs before big downloads.

## 2. Verification receipts (emulator, this session)

- Record → Stop & Save → "Saved: take-<ts>.wav"; `run-as` cat → `RIFF … WAVE audio, Microsoft PCM, 16 bit, mono 44100 Hz` ✅
- Play button flips to Stop; AudioFlinger createTrack logged ✅
- Mixer renders chain editor, no FATAL EXCEPTION; Apply to track runs ✅
- Export WAV → share sheet + valid file ✅
- Export M4A → `file` reports `ISO Media, MP4 v2 [ISO 14496-14]`, 3,232 bytes ✅
- Export stems (3 takes) → 6 files, each valid ✅
- Projects save → Load → "Loaded: session (1 tracks)" ✅
- Force-stop → relaunch → Mixer shows takes (cold-start scan) ✅
- `adb logcat -d -s AndroidRuntime:E` → 0 FATAL across all flows ✅

## 3. Open decision points (Forest, before publish)

1. **MP3 export**: recommendation **(b) M4A/AAC only, no MP3 deps**. Confirm or override.
2. **Store target**: F-Droid vs Play.
3. **Listing name**: "OpenTune" vs "OpenTune Studio".
4. **Publish sequence**: commit → tag `v0.2.0` → GitHub Release with APK asset. Awaits explicit go.
5. Package collision check `app.opentune.studio` on F-Droid/Play not done.

## 4. Next sessions attack plan (v0.3+)

Priority order, each independently shippable:

1. **Real-device audio verification** — everything above is emulator-verified only. Install on a physical device: mic input (real audio, not silence), playback latency, M4A encode of a long take (minutes, not 44 bytes), stems of a real mix. This is the single biggest unverified surface.
2. **Session persistence** — `SessionState` is in-memory + filesDir scan. A take deleted via system file manager but still listed in JSON projects will break Load. Add existence checks on load; consider DataStore for last-open-session.
3. **Effects correctness** — pitch shift/reverb/compressor are applied in place but never A/B'd against reference output. Add a golden-file test (known input → known DSP output, compare RMS/spectrum) for at least pitch and compressor.
4. **Export robustness** — M4aExporter handles empty/near-empty PCM (verified at 44 bytes) but long files (10 min+) and OOM on `ByteArray(samples.size * 2)` are untested. Stream from file instead of full in-memory PCM when length > threshold.
5. **UI polish** — no error toasts for failures, no progress indicators on long applies/exports, take list has no delete/rename. Low effort, high user-visible value.
6. **Release hygiene** — rotate keystore before store publish; add CI (GitHub Actions) running `test` + `assembleRelease` on push; F-Droid metadata if chosen.

## 5. Quick-start for the next session

```bash
cd ~/Work/projects/opentune
git branch --show-current            # opentune-v0.2
export JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java))))
export ANDROID_HOME=~/Android/Sdk
./gradlew test                       # expect 6/6 green
./gradlew assembleDebug              # expect green
# Emulator (if needed):
~/Android/Sdk/emulator/emulator -avd test -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot &
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.opentune.studio/.MainActivity
```