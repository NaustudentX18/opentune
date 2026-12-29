# OpenTune — v1.0 Audit & Attack Plan ("Better than BandLab, for free")

**Date:** 2026-12-29
**Baseline:** branch `opentune-v0.2`, HEAD `d789fd1` (v0.3 code). All state verified by reading the source in this session.
**Goal:** ship OpenTune v1.0.0 — a polished, non-destructive multitrack studio whose core loop (record/import → mix → master → export → projects) is fully wired, correct and pleasant to use, then push to GitHub and hand over.

---

## 1. Audit — what actually exists vs. what the README claims

The repo is ~1,900 lines across 17 Kotlin files. v0.2/v0.3 wires the basic loop, but the internals are fragile and the UX is a row of debug sliders. Evidence:

### 1.1 Correctness bugs in the DSP (`TarsosEngine.kt` companion, 453 lines)

| # | Bug | Evidence | Impact |
|---|---|---|---|
| D1 | **Pitch shift is mathematically wrong** | `pitchShift`: `factor = 2.0.pow(semitones)` → `timeStretch(samples, factor)` → `resample(stretched, (rate/factor).toInt(), rate)`. `resample` output length is `size * toRate / fromRate`, so the final length is `N·factor²` (e.g. +12 st → 4× longer). Direction is inverted. | Pitch shift unusable |
| D2 | **`timeStretch` is not a time-stretch** | "Simple granular stretch": copies 1024-sample grains every `1024/factor` samples **without windows or overlap-add**. Amplitude grows, length formula wrong, clicks at grain boundaries. | Pitch/time effects broken |
| D3 | **Compressor attack unused** | `attackCoef` computed, never read. | Transients not shaped |
| D4 | **Reverb is a single delay line, not reverb** | `delaySamples = decaySeconds * rate`; feedback hard-coded 0.5; "decaySeconds" is actually the delay time. 3 s decay = 132k-sample buffer with one echo. | Reverb sounds like a slap echo |
| D5 | **`mix` hard-clips and ignores all track settings** | Sums tracks 1:1 into a mono `ShortArray`, clips per-sample; no gain/pan/mute/solo; mono only. | No real mixer |
| D6 | **Compressor hardcodes 44100** | `attackCoef`/`releaseCoef` use literal 44100 instead of `rate`. | Wrong at other rates |
| D7 | **`readWav` ignores channel count** | Stereo files returned as interleaved "mono" samples. | Stereo import/mixes broken |

### 1.2 Engine / recording / playback (`TarsosEngine.kt`, `App.kt`)

| # | Issue | Impact |
|---|---|---|
| E1 | Recording buffers every sample in `mutableListOf<Short>` (boxed) in RAM, then writes on stop | OOM on long takes; stop blocks; no crash safety |
| E2 | No live level meter / timer | Dead recording UX |
| E3 | `AudioTrack` constructor buffer = `max(minBuf, samples.size * 2)` — allocates the whole take as the streaming buffer | 5-min take → 26 MB allocation; playback latency/stop quality poor |
| E4 | `play()` loads whole WAV into RAM; `stopPlayback()` from UI thread joins thread 200 ms | UI jank |
| E5 | `stopRecording` writes WAV on the UI thread | Jank |
| E6 | No audio import | Can't bring in beats/backing tracks |
| E7 | TarsosDSP library is declared but never imported | Dead dependency (remove) |

### 1.3 Data model / projects

| # | Issue | Impact |
|---|---|---|
| P1 | A "track" is a bare `File` in a global `SessionState` object | No metadata, no persistence of anything but selection |
| P2 | `ProjectsScreen` saves each track with `EffectChain(emptyList())` — **all mixer edits are lost on save** | Projects don't restore mixes |
| P3 | Effects are applied **destructively** to the take (`applyEffectsTo` overwrites the file) | No undo, no A/B, original destroyed |
| P4 | Mixes are appended as tracks; no separation of takes vs renders | Mixing a mix compounds |
| P5 | Cold-start scan only finds `take-*.wav` in `filesDir` root; mixes/stems/imports vanish from list; no session autosave | Resume broken |
| P6 | JSON v1 project format has no version/fields for gain/pan/master | — |
| P7 | Delete take does not warn when projects reference it; load filters missing files but has no repair | Silent data loss |

### 1.4 UI (Compose, ~800 lines)

| # | Issue | Impact |
|---|---|---|
| U1 | Bare `MaterialTheme` default purple light-ish scheme | Not a studio app |
| U2 | No waveform display anywhere, no level meter, no timer | Feels like a debug screen |
| U3 | Mixer: 6 stacked raw sliders per track card, always expanded; destructive "Apply to track"; no gain/pan/mute/solo; no presets | Unusable for real mixing |
| U4 | Mastering applies a chain destructively to the *selected take* (not the mix) | Wrong mental model |
| U5 | Export only exports the selected take; no mix export; no stems UI (stems buried in Mixer, no share) | Can't ship a song |
| U6 | `FileProvider` paths only expose `takes/`, `projects/`, `exports/` — but takes live in root and stems in `stems/` | Sharing stems crashes (`IllegalArgumentException`) |
| U7 | No progress for renders; silent failure paths in mixer effect apply (`catch (_: Exception) {}`) | Bad feedback |
| U8 | Recording status never shows elapsed time; stop button enabled while not recording | Confusing |
| U9 | `ProjectsScreen` duplicate imports; project name always "session" | Sloppy |
| U10 | `rec_title` string is "OpenTune" (nav label shows app name instead of "Record") | Bug |

### 1.5 Release hygiene

- `versionName = "0.2.0"` while v0.3 is committed; no tag for v0.3.
- Keystore password hardcoded in `build.gradle.kts`; keystore committed (acceptable for v0.x, keep repo-committed fallback but allow env override).
- No CI workflow.
- README still describes v0.2 and "TarsosDSP engine"; comparison table claims features that were engine-only.
- Tests: 13 (DSP golden + effect chain + project round-trip). No tests for mix, pitch, reverb, session, renderer.

---

## 2. v1.0 target — "full polished better-than-BandLab experience"

The differentiators vs. BandLab, all free and offline:
**unlimited tracks & effect chains, non-destructive mixing with per-track gain/pan/mute/solo + chain presets, free mastering presets, mixdown + stem export (WAV & M4A), audio import, session resume, zero accounts/ads/telemetry.**

### 2.1 Architecture (clean cutover, no shims)

```
app/src/main/java/app/opentune/studio/
├── App.kt                      # engine + session singletons (filesDir-backed)
├── MainActivity.kt             # OpenTuneTheme + MainScreen
├── audio/core/
│   ├── Effect.kt               # Effect (incl. Gain), EffectChain, ChainParams, presets  [CONTRACT]
│   ├── AudioEngine.kt          # device IO boundary + MixInput                              [CONTRACT]
│   ├── Dsp.kt                  # pure-Kotlin DSP (WSOLA, stereo mix, WAV I/O)              [agent A]
│   └── Renderer.kt             # file pipeline: renderTrack, renderMix, peaks, duration   [agent A]
├── audio/engine/
│   └── AndroidAudioEngine.kt   # streaming AudioRecord/AudioTrack (disk-backed recording)  [agent C]
├── audio/android/
│   └── AudioImporter.kt        # SAF uri → 44.1k mono WAV (WAV direct / MediaExtractor+Codec) [agent C]
├── export/
│   ├── WavExporter.kt          # copy/render WAV                                              [agent C]
│   └── M4aExporter.kt          # stereo-aware streaming AAC encoder                          [agent C]
├── project/
│   ├── Project.kt              # Project, ProjectTrack, MasterSettings, MasterPresets        [CONTRACT]
│   └── ProjectStore.kt         # JSON v2 + v1 compat                                         [agent B]
├── session/
│   └── StudioSession.kt        # observable session state, autosave, project ops             [agent B]
└── ui/
    ├── Theme.kt                # dark studio theme                                          [main]
    ├── Components.kt           # Waveform, LabeledSlider, LevelMeter, StatusBanner, ...     [main]
    ├── MainScreen.kt           # 5-tab bottom nav                                           [main]
    ├── RecorderScreen.kt       # record/import/take cards                                   [agent D]
    ├── MixerScreen.kt          # track cards: gain/pan/mute/solo, presets, chain, preview   [agent D]
    ├── MasteringScreen.kt      # presets + sliders + preview mastered mix                   [agent E]
    ├── ExportScreen.kt         # mix / selected / stems × WAV/M4A + share                   [agent E]
    ├── ProjectsScreen.kt       # save/load/rename/delete/new                                 [agent E]
    └── ShareUtils.kt           # FileProvider share                                          [main]
```

### 2.2 Slices (parallel, disjoint files)

| Slice | Owner | Files | Acceptance |
|---|---|---|---|
| **A. DSP + Renderer** | subagent | `audio/core/Dsp.kt`, `audio/core/Renderer.kt`, `audio/core/DspTest.kt`, `audio/core/RendererTest.kt` | All tests pass: pitch shift preserves length & raises frequency, time-stretch preserves pitch with correct length, reverb decays, compressor ratio 1 transparent + attack works, limiter caps, EQ boosts/cuts, gain, stereo mix gain/pan/mute/solo, master chain, peaks, WAV mono/stereo round-trip |
| **B. Project + Session** | subagent | `project/ProjectStore.kt`, `session/StudioSession.kt`, `project/ProjectStoreTest.kt`, `session/StudioSessionTest.kt` (update `EffectChainTest.kt` constructors) | JSON v2 round-trip incl. master/gain/pan/solo/Gain effect; v1 fixture loads; session restore/add/remove/rename/autosave/load with missing files; tests green |
| **C. Android engine + import + exporters** | subagent | `audio/engine/AndroidAudioEngine.kt`, `audio/android/AudioImporter.kt`, `export/M4aExporter.kt`, `export/WavExporter.kt` (delete `audio/tarsos/`) | Streaming record to disk with header patch + live peak; streaming playback with small buffer + onComplete; importer handles WAV + compressed; M4A stereo/192k; compiles |
| **D. Recorder + Mixer UI** | subagent | `ui/RecorderScreen.kt`, `ui/MixerScreen.kt` | Record w/ timer+meter, import button, take cards w/ waveform/play/select/rename/delete; mixer gain/pan/mute/solo, preset chips, sliders bound to session chain, preview, render mix |
| **E. Mastering/Export/Projects UI** | subagent | `ui/MasteringScreen.kt`, `ui/ExportScreen.kt`, `ui/ProjectsScreen.kt` | Presets + sliders persist to session.master; export mix/selected/stems WAV+M4A with progress & share; projects save dialog/load/rename/delete/new |
| **F. Foundation + ship** | main | contracts, `App.kt`, `MainActivity.kt`, `Theme.kt`, `Components.kt`, `MainScreen.kt`, `ShareUtils.kt`, `file_paths.xml`, `strings.xml`, gradle/CI/README, emulator smoke, tag/release, handover | Builds green, tests green, emulator flows verified, pushed |

### 2.3 Contracts (fixed before implementation)

See the source files `audio/core/Effect.kt`, `audio/core/AudioEngine.kt`, `project/Project.kt` written as part of this plan. Key signatures:

```kotlin
// audio/core/Dsp.kt (pure Kotlin, no Android imports)
data class WavData(val samples: ShortArray, val sampleRate: Int, val channels: Int)
data class MixTrack(val samples: ShortArray, val sampleRate: Int, val channels: Int,
    val gainDb: Double = 0.0, val pan: Double = 0.0, val muted: Boolean = false,
    val solo: Boolean = false, val chain: EffectChain = EffectChain(emptyList()))
object Dsp {
    fun applyChain(samples: ShortArray, rate: Int, chain: EffectChain): ShortArray
    fun applyEffect(samples: ShortArray, rate: Int, effect: Effect): ShortArray
    fun pitchShift(samples: ShortArray, rate: Int, semitones: Double): ShortArray
    fun timeStretch(samples: ShortArray, factor: Double): ShortArray
    fun resample(samples: ShortArray, fromRate: Int, toRate: Int): ShortArray
    fun reverb(samples: ShortArray, rate: Int, wet: Float, decaySeconds: Float): ShortArray
    fun compress(samples: ShortArray, rate: Int, c: Effect.Compressor): ShortArray
    fun equalize(samples: ShortArray, rate: Int, eq: Effect.Equalizer): ShortArray
    fun biquadPeaking(samples: ShortArray, rate: Int, freqHz: Double, gainDb: Double, q: Double): ShortArray
    fun limit(samples: ShortArray, ceilingDb: Double): ShortArray
    fun gain(samples: ShortArray, gainDb: Double): ShortArray
    fun mix(tracks: List<MixTrack>, rate: Int, master: EffectChain? = null): ShortArray // stereo interleaved
    fun peaks(samples: ShortArray, channels: Int, buckets: Int): FloatArray
    fun writeWav(file: File, samples: ShortArray, sampleRate: Int, channels: Int)
    fun readWav(file: File): WavData
    fun wavSampleRate(file: File): Int
    fun wavChannels(file: File): Int
    fun wavDataOffset(file: File): Long
    fun wavDataLength(file: File): Int
}

// audio/core/Renderer.kt
object Renderer {
    fun renderTrack(input: File, output: File, chain: EffectChain)       // mono 44.1k WAV
    fun renderMix(inputs: List<MixInput>, master: EffectChain?, output: File) // stereo 44.1k WAV
    fun peaks(file: File, buckets: Int = 160): FloatArray
    fun durationMs(file: File): Long
}

// audio/engine/AndroidAudioEngine.kt
class AndroidAudioEngine(tmpDir: File) : AudioEngine

// audio/android/AudioImporter.kt
object AudioImporter {
    fun importToWav(context: Context, uri: Uri, outDir: File): File // import-<ts>.wav, 44.1k mono
}

// session/StudioSession.kt
class StudioSession(filesDir: File) {
    val tracks: SnapshotStateList<ProjectTrack>
    var selectedId: String?; var master: MasterSettings; var projectName: String; var currentProjectFile: File?
    val selectedTrack: ProjectTrack?
    fun select(id: String?)
    fun restore()                      // load session.json autosave + scan take-*.wav/import-*.wav, drop missing
    fun addTake(file: File, name: String? = null, imported: Boolean = false): ProjectTrack
    fun removeTrack(id: String, deleteFile: Boolean = true): Boolean
    fun renameTrack(id: String, newName: String): Boolean   // renames file on disk too
    fun updateTrack(id: String, transform: (ProjectTrack) -> ProjectTrack): Boolean
    fun setMaster(settings: MasterSettings)
    fun clearSession()
    fun toProject(): Project
    fun saveProject(projectsDir: File): File
    fun loadProject(file: File): LoadResult
    fun autosave()
    data class LoadResult(val project: Project, val loaded: Int, val missing: Int)
}

// project/ProjectStore.kt
object ProjectStore {
    fun save(project: Project, file: File)
    fun load(file: File): Project
}
```

### 2.4 DSP design notes (Slice A)

- **timeStretch (WSOLA)**: Hann-windowed frames, synthesis hop = frame/2 (Hann at 50 % overlap sums to 1), analysis hop = synthHop / factor; search input position near `outPos / factor` (± search radius) maximizing correlation with the natural continuation of the previous frame (coarse decimated correlation is fine). Output length ≈ `round(N * factor)`. `factor == 1.0` returns input unchanged.
- **pitchShift**: `r = 2^(semitones/12)`; `stretched = timeStretch(samples, r)`; `resample(stretched, rate, round(rate / r))` → output length ≈ N (same duration), frequency × r. `semitones == 0` returns input.
- **resample(samples, fromRate, toRate)**: **preserves duration** — `outLen = size * toRate / fromRate`, linear interpolation at `idx * fromRate / toRate`.
- **reverb**: Schroeder — 4 parallel feedback combs (~29.7/37.1/41.1/43.7 ms) + 2 series allpasses (5.0/1.7 ms). Comb feedback from RT60: `g = 10^(-3 * delaySec / decaySeconds)`. Dry + wet mix; `wet <= 0` returns input; normalize/clamp so no hard clipping on sine.
- **compress**: peak envelope with `attackCoef`/`releaseCoef` using `rate` (not 44100); attack applies when envelope rises, release when falling; gain in dB: if `envDb > threshold` then `outDb = threshold + (envDb - threshold)/ratio`; ratio 1 transparent; below threshold leaves samples bit-exact.
- **limit**: existing ceiling law (full-scale 32768, 0 dB transparent, -6 dB caps peaks) — keep.
- **equalize**: peaking biquads per band (existing law is correct); gain 0 must be transparent.
- **gain**: `10^(db/20)` scale, clamp.
- **mix** (stereo interleaved at `rate`): per track — downmix stereo→mono (average), resample to `rate` if needed, apply chain, apply gain; solo rule: if any non-muted track is solo, only solo tracks audible; muted never audible; constant-power pan `L = cos((pan+1)π/4)`, `R = sin((pan+1)π/4)`; sum into Float accumulator; apply master chain per channel (deinterleave → `applyChain` → interleave); convert to Short with clamp. Output length = max track length.
- **peaks**: bucket maxima of |sample| over downmixed mono, normalized by 32768 → `FloatArray(buckets)` (last partial bucket averaged over actual span; empty input → zeros).
- **WAV I/O**: 16-bit PCM, mono/stereo, chunk-walking header parser; `writeWav` chunked (avoid one huge allocation); header helpers walk chunks.

### 2.5 Engine design notes (Slice C)

- **Recording** (`AndroidAudioEngine`): stream directly to `tmpDir/recording.wav` — write a 44-byte placeholder header, append PCM chunks from the `AudioRecord` thread via `BufferedOutputStream`; update `recordingPeak` (`AtomicInteger`, peak of last chunk, 0..1); on `stopRecording(outDir)` stop AudioRecord, join the thread, patch RIFF/data sizes with `RandomAccessFile`, move to `outDir/take-<ts>.wav` (create dirs). Throws from `startRecording` if `AudioRecord` fails to initialize (`state != STATE_INITIALIZED`). Memory use O(1).
- **Playback**: stream from `FileInputStream` at `Dsp.wavDataOffset`; AudioTrack buffer = small (`maxOf(minBuf, 8192)` bytes worth of frames) — never the whole file; support mono/stereo via `Dsp.wavChannels`; `stopPlayback()` idempotent, does not invoke `onComplete`; natural end invokes `onComplete` on the playback thread (UI marshals to main).
- **AudioImporter**: copy content URI to temp file; if RIFF header → `Dsp.readWav` → downmix mono → resample 44100 → write `import-<ts>.wav`; else `MediaExtractor` + `MediaCodec` decode audio track to PCM (handle PCM 16-bit and float output) → downmix/resample → WAV; clean up temp files; throw `IOException` with a clear message on unsupported codecs.
- **M4aExporter**: stereo-aware (`Dsp.wavChannels`), bitrate 192000, streaming from `RandomAccessFile` (single open per export), EOS sequencing as in v0.3 (which is verified working); keep `exportPcm` API if useful, else delete unused paths.
- **WavExporter**: copy input→output (ensures parent dirs).

---

## 3. Non-goals for v1.0 (explicit)

No cloud/social/collab, no AI, no MIDI, no timeline arrangement/overdub monitoring, no MP3 (M4A/AAC is the compressed format), no NDK/Oboe, no Play/F-Droid store submission. Keep `audio/core` pure Kotlin (no Android imports).

## 4. Verification plan (after last edit)

1. `./gradlew test` — all unit tests green (DSP, Renderer, ProjectStore, StudioSession, EffectChain).
2. `./gradlew assembleDebug assembleRelease` — green; release APK inspected (package `app.opentune.studio`, version `1.0.0`/3, permissions unchanged: RECORD_AUDIO only on API 29+, no INTERNET).
3. Emulator end-to-end: install debug APK; push a generated sine WAV to `/sdcard/Download/`; import via SAF UI; record silence via mic; verify take streaming file + duration; mixer: set gain/pan/mute/solo, apply preset, preview, render mix; mastering preset + preview; export mix WAV + M4A + selected + stems, pull files and `file`-verify (RIFF PCM stereo / ISO Media MP4); project save → force-stop → relaunch auto-resume → project load; delete/rename take; `logcat -s AndroidRuntime:E` = 0 FATAL.
4. `git push` branch + `main`, tag `v1.0.0`, GitHub Release with release APK asset.
5. `docs/HANDOVER5.md` — state, receipts, remaining work, fresh-session quick start.
