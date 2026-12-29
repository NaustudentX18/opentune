# OpenTune v1.1.0 — Physical Device Test Checklist

Status: **NOT RUN** (no physical Android device attached on 2026-12-29). Emulator receipts are in `docs/HANDOVER7.md` §2. Everything below is unverified on real hardware.

APK: `app/build/outputs/apk/release/app-release.apk` (versionName 1.1.0, versionCode 4, sha256 `f0b3c4ce0e784d81dcb2ed0c2aeb2a2f4da713f74e839b102749bbed88f39760`).

## Install & first launch
- [ ] Install release APK (`adb install app-release.apk` or tap the file on device); no signature/package conflict.
- [ ] Launch; Recorder renders; POST_NOTIFICATIONS prompt (Android 13+) appears once; deny → app still records with no crash; allow → Recording notification appears.
- [ ] Grant RECORD_AUDIO when prompted (Android 9–14 behaviour).

## Recording — real mic audio
- [ ] Record 10 s of speech; playback is audible, in sync, no clipping/distortion; waveform shows non-flat peaks.
- [ ] Record 30 s with **metronome ON, count-in 2 bars**; hear 2 bars of clicks (accent on beat 1), capture starts after count-in; click timing matches BPM 60 and BPM 180.
- [ ] **Overdub**: import/record a backing take, enable "Play mix while recording", record a second pass; both tracks in sync; click stays in time; no crash on stop.
- [ ] **Screen-off / background recording**: start recording, press power (screen off), wait 15 s, wake, Stop & Save → full 15+ s take saved. Repeat with Home + app in background.
- [ ] Recording notification **Stop** action while backgrounded saves exactly one take (check `2 takes` after returning).
- [ ] Audio focus: during playback, trigger another app's audio (music/navigation/call). Call/other app → playback stops (or ducks on transient duck); no stuck audio. Logcat `OpenTuneAudioFocus` shows request/abandon/loss.
- [ ] Playback notification shows file name + Stop; Stop from notification stops audio; notification disappears at natural end.
- [ ] Earbuds/headphone route: record and play through wired/BT; no feedback loop on speaker.

## Editing & mixing
- [ ] Mixer Edit panel: trim start/end, fade in/out, normalize persist across cold start (`session.json` fields); audible effect on preview and mix.
- [ ] Undo/Redo: volume drag = one undo step; delete take then Undo restores the file; rename take then Undo renames the file back.
- [ ] Effects presets + custom sliders render into the mix (A/B against clean).
- [ ] Mix render on a multi-minute project: progress advances, Cancel aborts and leaves no partial file, large-mix warning appears if huge.
- [ ] Mastering presets + preview audible; Undo/Redo works.

## Export
- [ ] Export Mix WAV / M4A share sheet → send to another app (Files, messaging, Drive) and verify the received file plays.
- [ ] M4A bitrate 128 / 192 / 256 produces different file sizes; all play.
- [ ] **Save to Music/OpenTune** (WAV + M4A) → visible in device music player / Files app under `Music/OpenTune`; on Android 9 the storage permission fallback works.
- [ ] Export Selected Track WAV/M4A and Stems (WAV/M4A) for a 3+ track project; stems are individually playable and aligned.
- [ ] Export history survives switching tabs; Share from history works.

## Projects
- [ ] Save project → cold start → Projects shows `Editing: <name> · project-….json`; Save again overwrites the same file (no duplicate).
- [ ] Rename a take → saved projects relink (no "missing" on load).
- [ ] Delete a take file externally then Load project → `(N tracks, 1 missing)` + "Save repaired project" rewrites the file.
- [ ] Export bundle via SAF → zip contains `project.json` + `tracks/*.wav`; Import bundle on a clean install restores tracks, mixer/edit/master settings.
- [ ] Empty legacy 44-byte takes show "Empty" and "Remove N empty takes" clears them.

## Import & edge cases
- [ ] Import WAV, MP3, M4A, OGG, FLAC via system picker; each normalizes to mono 44.1 kHz WAV and plays.
- [ ] Import a 10-minute file; waveform renders (streaming peaks) without OOM.
- [ ] Record + export a 10-minute take to M4A (streaming) without OOM.
- [ ] Empty-input M4A export path shows a clear error (if reachable via empty take).
- [ ] Rotation / process death mid-session: autosave restores takes and settings.

## A11y
- [ ] TalkBack: waveform, level meter, sliders read formatted values, status banners announce, nav items labeled.

## Receipts to record
- Device model, Android version, build fingerprint (`adb shell getprop ro.build.fingerprint`).
- APK sha256, install/launch timestamp, logcat `AndroidRuntime:E` (expect empty), `OpenTuneAudioFocus` lines.
- Any failures with exact steps + logcat.
