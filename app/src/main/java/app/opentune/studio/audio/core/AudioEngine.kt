package app.opentune.studio.audio.core

import java.io.File

/**
 * One track's mix settings as the file-based renderer consumes them.
 * (Dsp.mix works on decoded samples: see [MixTrack] in Dsp.kt.)
 */
data class MixInput(
    val file: File,
    val gainDb: Double = 0.0,
    val pan: Double = 0.0,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val chain: EffectChain = EffectChain(emptyList()),
    // v3 edit fields mirroring ProjectTrack; consumed by Renderer/EditOps.
    val trimStartMs: Long = 0,
    val trimEndMs: Long = 0,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val offsetMs: Long = 0,
    val normalize: Boolean = false,
)

/**
 * The engine swap boundary: device IO only (record/play). Pure Kotlin, no
 * Android imports. File-level DSP rendering lives in [Renderer]; a native
 * engine (Oboe/miniaudio) in v2 must implement exactly this interface.
 */
interface AudioEngine {
    val isRecording: Boolean
    val isPlaying: Boolean

    /** Peak input level 0..1 of the active recording; 0 when idle. */
    val recordingPeak: Float

    /** Begin capturing mic input at [sampleRate] Hz to disk. Throws on failure. */
    fun startRecording(sampleRate: Int)

    /** Stop capture and return the recorded WAV as a file in [outDir]. */
    fun stopRecording(outDir: File): File

    /**
     * Begin streaming playback of [file]. Replaces any in-flight playback.
     * [onComplete] is invoked off the main thread when the file reaches its
     * natural end (not when stopped via [stopPlayback]).
     * [foreground] = false skips audio-focus takeover and the playback
     * notification (count-in clicks, metronome loop, overdub backing).
     */
    fun play(file: File, foreground: Boolean = true, onComplete: (() -> Unit)? = null)

    /** Stop playback, if any. Idempotent. Does not stop an in-flight recording. */
    fun stopPlayback()

    /**
     * Loop [file] on a second output that does not replace [play] and does not
     * stop recording. Used so a metronome can run under an overdub mix.
     * Default no-op for engines that only have one playback voice.
     */
    fun startClickLoop(file: File) {}

    /** Stop a loop started by [startClickLoop]. Idempotent. Does not stop [play] or recording. */
    fun stopClickLoop() {}

    /** Release all resources. Idempotent. */
    fun release()
}
