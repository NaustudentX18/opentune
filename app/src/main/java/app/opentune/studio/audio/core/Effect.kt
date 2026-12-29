package app.opentune.studio.audio.core

/**
 * A chain of effects applied in order. Pure data: no Android, no DSP deps.
 * The engine interprets these; the UI only composes them.
 */
data class EffectChain(val effects: List<Effect>)

sealed interface Effect {
    /** Shift pitch by [semitones] (can be fractional). */
    data class PitchShift(val semitones: Double) : Effect

    /** Stretch/compress time by [factor] (>1 = slower, <1 = faster). */
    data class TimeStretch(val factor: Double) : Effect

    /** Add reverb with [wet] 0..1 and [decaySeconds]. */
    data class Reverb(val wet: Float, val decaySeconds: Float) : Effect

    /** Compress with [thresholdDb], [ratio], [attackMs], [releaseMs]. */
    data class Compressor(val thresholdDb: Double, val ratio: Double, val attackMs: Double, val releaseMs: Double) : Effect

    /** Parametric EQ: [gainsDb] per band, [frequenciesHz] per band, [qFactors] per band. */
    data class Equalizer(val gainsDb: List<Double>, val frequenciesHz: List<Double>, val qFactors: List<Double>) : Effect

    /** Peak limiter at [ceilingDb]. */
    data class Limiter(val ceilingDb: Double) : Effect
}