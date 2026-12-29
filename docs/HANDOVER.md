# OpenTune — Build Handover

**Date:** 2026-12-29
**Status:** Design approved (platform + scope + name + stack chosen in chat). No code written yet. This document is the single source of truth for a fresh session to build OpenTune from zero.
**Do not re-litigate the approved decisions below. Do not re-download or re-analyze BandLab — all evidence is already on disk (paths listed).**

---

## 1. What OpenTune is

A free, open-source Android music studio that unlocks everything BandLab paywalls:

- Unlimited tracks (BandLab's member cap: 32)
- All effects free (BandLab premium AutoPitch, Voice Cleaner, premium FX)
- Mastering chain free (BandLab custom mastering presets require Membership)
- Per-track stem export free (BandLab "Download Stems" is member-only)
- WAV/MP3/M4A export, project save/load
- Zero ads, zero accounts, zero AI-token metering

**Name:** OpenTune (approved). Package id: `app.opentune.studio` (suggested; free to adjust if the name collides on F-Droid/Play — check before publishing, not before building).

**License:** Apache-2.0 (matches TarsosDSP dependency license; permissive, contributor-friendly).

## 2. Approved decisions (chat, 2026-12-29)

| Decision | Choice |
|---|---|
| Platform | Android APK |
| Scope | Full studio: recording + multitrack mixing + effects + mastering + stems + export |
| Name | OpenTune |
| Stack | **Approach A**: Kotlin + Jetpack Compose + TarsosDSP (pure JVM audio, no NDK) |

Stack rationale (why not B/C): no Android SDK/NDK exists on this machine yet; pure-JVM audio lets us actually build and verify headlessly, with a clean `audio-core` interface boundary so a native Oboe engine can swap in later (v2) without touching UI. Flutter/RN rejected: JS DSP too weak for a studio.

## 3. Evidence base (already on disk — do not redo)

BandLab 11.39.2 (latest, versionCode 11390200, released 2026-12-23) was pulled and REA-analyzed on 2026-12-25/29:

- Full APKMirror bundle: `/home/forest/tmp/competitor-apks/bandlab.apkm` (104 MB, base.apk + arm64/armv7 splits + 8 locales)
- Extracted base.apk: `/home/forest/tmp/competitor-apks/bandlab_unzip/base.apk` and `/tmp/base.apk` (SHA-256 `68a448fdbd288c08b2e1a57e77df50688d4304155658ed827a48af3125393c95`)
- Key REA findings that shaped OpenTune's feature list:
  - Monetization is server-driven (Purchasely SDK + Play Billing + custom AWS OTP path) → OpenTune has none of that; entitlements are simply "free, forever"
  - AI features are token-metered (`WalletService.getTokensBalance()`, refund-on-failure strings) → OpenTune v1 skips AI video/harmonizer/compose; they are not the moat and cost tokens
  - Real engineering moat is the native audio engine: `libbandlab_audio_engine.so` (11.9 MB), `libmadonna.so` (auto-mix/transcription/tagging, ONNX runtime), `libBinauralizer.so` (7.2 MB), Sony 360 RA HRTF assets → OpenTune v1 uses TarsosDSP; the interface boundary allows a later native engine
  - Member-gated Studio tooling confirmed from strings: premium AutoPitch, Voice Cleaner, 32-track limit, premium effects, Mastering custom presets, stems download, beat purchase
- Signature: BandLab Singapore (`O=Bandlab, OU=Android department`, fp `b04dde1b…`) + Google Play app signing (`3257d599…`)

## 4. Build environment

**Present:** Java (temurin-21 via mise, `java -version` = 21.0.13.1), REA MCP server (connected, working — used it on BandLab), git.

**Missing — install before building:**
1. Android SDK cmdline-tools → `~/Android/Sdk` (set `ANDROID_HOME`)
2. `sdkmanager "platforms;android-35" "build-tools;35.0.0"`
3. Gradle wrapper ships with the project (no system Gradle needed)
4. `local.properties` with `sdk.dir=/home/forest/Android/Sdk` (gitignored)

**Verification tooling available:** REA MCP (`mcp-rea` subcommands: `open_binary`, `inspect_android_package`, `inspect_android_class`, `search_android_classes`, `inspect_android_method`, `decode_android_resources`, `inspect_apk_signature`) — we will run REA on OpenTune's own APK as the final proof, mirroring how we analyzed BandLab.

## 5. Architecture (v1)

```
app/                      Android app module
  src/main/java/app/opentune/studio/
    ui/                   Compose screens (Recorder, Mixer, Mastering, Export, Projects)
    audio/
      core/               AudioEngine interface (record/play/process/export) — the swap boundary
      tarsos/             TarsosDSP implementation (AudioRecord in, AudioTrack out, DSP chain)
      effects/            PitchShift, TimeStretch, Reverb, Compressor, EQ, Limiter (all free)
      mastering/          Mastering chain (Limiter + EQ + stereo widening)
    project/              Save/load project JSON (track list, effect chains, mix levels)
    export/               WAV (own encoder) + MP3 (lame) + M4A/AAC (MediaCodec)
    storage/              Project + audio file storage under app-private dir
  src/main/res/           Compose theme, strings (no ads/paywall strings)
gradle/                   Wrapper
```

**Dependency rules:**
- `audio-core` is pure Kotlin interfaces; no Android imports inside it
- TarsosDSP (`be.tarsos.dsp:core`) Apache-2.0 — the only audio DSP dep
- No Firebase, no analytics, no ads SDK, no account system
- Min SDK 28 (same as BandLab — Android 9+), target SDK 35

## 6. Build & verify sequence (for the fresh session)

1. Install Android SDK cmdline-tools (see §4), accept licenses
2. Scaffold Gradle project (AGP + Kotlin + Compose BOM), minSdk 28 / target 35
3. Implement `audio-core` interfaces first (TDD: interface tests with fake engine)
4. Implement TarsosDSP engine behind the interface
5. UI: recorder → mixer → mastering → export, each screen functional before the next
6. `./gradlew assembleDebug` → APK at `app/build/outputs/apk/debug/`
7. **Verify with REA** (mirrors the BandLab analysis):
   - `mcp-rea open_binary <apk>` → `inspect_android_package --detail summary` (components, permissions)
   - `decode_android_resources` (needs `apktool` on PATH — already symlinked at `/usr/local/bin/apktool`, jar at `~/.local/share/rea-tools/apktool.jar`)
   - `inspect_apk_signature` (self-consistency)
   - Confirm: no ad/analytics/account SDKs in the component inventory; permissions minimal (RECORD_AUDIO, no internet required for core studio)
8. Report APK path + SHA-256 + REA verification results to Forest

## 7. Constraints (hard)

- **Never commit without explicit ask** (Forest's rule). Build, verify, report; commit only when told.
- **No paywalls, no ads, no accounts** — that is the entire point of OpenTune.
- **Do not touch BandLab artifacts** in `/home/forest/tmp/competitor-apks/` — read-only evidence.
- **Do not re-analyze BandLab** — evidence above is complete.
- Keep `audio-core` engine-agnostic: any native engine later must fit the same interface.
- This machine: 6 cores / 16 GiB — Gradle daemon on, but avoid parallel full builds; one `assembleDebug` at a time.

## 8. Out of scope for v1 (explicitly deferred, not "TODO stubs")

- AI features (video, harmonizer, compose) — token-metered in BandLab, not the moat
- Social feed / collab / Boost promotion — server-side, needs infra
- Native audio engine (Oboe/miniaudio) — v2 candidate behind the same interface
- Beat store / stem marketplace — BandLab's revenue side; OpenTune stays free
- iOS/desktop — Android only for v1

## 9. Open questions for Forest (answer before publishing, not before building)

1. Publish target: F-Droid only, Play Store, or both? (Affects signing + listing, not the build.)
2. App name spelling on store listings: "OpenTune" vs "OpenTune Studio"?
3. Icon/branding: generate placeholder or design later?

**These do not block building the APK. Build first, ask later.**