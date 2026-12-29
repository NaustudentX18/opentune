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
     */
    fun play(file: File, onComplete: (() -> Unit)? = null)

    /** Stop playback, if any. Idempotent. */
    fun stopPlayback()

    /** Release all resources. Idempotent. */
    fun release()
}
