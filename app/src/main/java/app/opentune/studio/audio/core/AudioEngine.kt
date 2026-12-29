package app.opentune.studio.audio.core

import java.io.File

/**
 * The engine swap boundary. Pure Kotlin, no Android imports.
 * A native engine (Oboe/miniaudio) in v2 must implement exactly this.
 */
interface AudioEngine {
    val isRecording: Boolean
    val isPlaying: Boolean

    /** Begin capturing mic input at [sampleRate] Hz. Throws on failure. */
    fun startRecording(sampleRate: Int)

    /** Stop capture and return the recorded PCM as a file in [outDir]. */
    fun stopRecording(outDir: File): File

    /** Begin playing back the audio file. Replaces any in-flight playback. */
    fun play(file: File)

    /** Stop playback, if any. Idempotent. */
    fun stopPlayback()

    /**
     * Apply [effect] chain to the PCM samples in [input] and write the
     * processed audio to [output]. Pure function over buffers; the engine
     * owns I/O.
     */
    fun applyEffects(input: File, output: File, effect: EffectChain)

    /** Mix [tracks] (PCM files) into a single stereo mix at [output]. */
    fun mix(tracks: List<File>, output: File)

    /** Release all native resources. Idempotent. */
    fun release()
}