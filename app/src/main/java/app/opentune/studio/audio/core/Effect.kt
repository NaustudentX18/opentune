package app.opentune.studio.audio.core

/**
 * A chain of effects applied in order. Pure data: no Android, no DSP deps.
 * The engine interprets these; the UI only composes them.
 */
data class EffectChain(val effects: List<Effect>) {
    val isEmpty: Boolean get() = effects.isEmpty()

    companion object {
        val EMPTY = EffectChain(emptyList())
    }
}

sealed interface Effect {
    /** Shift pitch by [semitones] (can be fractional). Duration is preserved. */
    data class PitchShift(val semitones: Double) : Effect

    /** Stretch/compress time by [factor] (>1 = slower/longer, <1 = faster/shorter), pitch preserved. */
    data class TimeStretch(val factor: Double) : Effect

    /** Add reverb with [wet] 0..1 and [decaySeconds] RT60 decay. */
    data class Reverb(val wet: Float, val decaySeconds: Float) : Effect

    /** Compress with [thresholdDb], [ratio], [attackMs], [releaseMs]. */
    data class Compressor(val thresholdDb: Double, val ratio: Double, val attackMs: Double, val releaseMs: Double) : Effect

    /** Parametric EQ: [gainsDb] per band, [frequenciesHz] per band, [qFactors] per band. */
    data class Equalizer(val gainsDb: List<Double>, val frequenciesHz: List<Double>, val qFactors: List<Double>) : Effect

    /** Peak limiter at [ceilingDb]. */
    data class Limiter(val ceilingDb: Double) : Effect

    /** Flat gain in dB. */
    data class Gain(val gainDb: Double) : Effect
}

/** Three-band EQ frequencies used by track chains and the master bus. */
val EQ_BAND_FREQS: List<Double> = listOf(120.0, 1000.0, 6000.0)
val EQ_BAND_Q: List<Double> = listOf(0.707, 0.707, 0.707)

/**
 * Flat parameter view of a track chain. UI sliders bind to this; presets are
 * just named [ChainParams]. [toChain] and [EffectChain.toParams] are exact
 * inverses for chains built here.
 */
data class ChainParams(
    val pitchSemitones: Double = 0.0,
    val reverbWet: Float = 0f,
    val reverbDecay: Float = 1.0f,
    val compThresholdDb: Double = -12.0,
    val compRatio: Double = 1.0,
    val limiterCeilingDb: Double = 0.0,
    val eqBassDb: Double = 0.0,
    val eqMidDb: Double = 0.0,
    val eqTrebleDb: Double = 0.0,
) {
    fun toChain(): EffectChain {
        val fx = mutableListOf<Effect>()
        if (pitchSemitones != 0.0) fx.add(Effect.PitchShift(pitchSemitones))
        if (eqBassDb != 0.0 || eqMidDb != 0.0 || eqTrebleDb != 0.0) {
            fx.add(Effect.Equalizer(listOf(eqBassDb, eqMidDb, eqTrebleDb), EQ_BAND_FREQS, EQ_BAND_Q))
        }
        if (compRatio > 1.0) {
            fx.add(Effect.Compressor(compThresholdDb, compRatio, 10.0, 120.0))
        }
        if (reverbWet > 0f) fx.add(Effect.Reverb(reverbWet, reverbDecay))
        if (limiterCeilingDb < 0.0) fx.add(Effect.Limiter(limiterCeilingDb))
        return EffectChain(fx)
    }
}

/** Read the known chain parameters back out of a [EffectChain]; unknown effects are ignored. */
fun EffectChain.toParams(): ChainParams {
    var p = ChainParams()
    for (e in effects) {
        when (e) {
            is Effect.PitchShift -> p = p.copy(pitchSemitones = e.semitones)
            is Effect.Reverb -> p = p.copy(reverbWet = e.wet, reverbDecay = e.decaySeconds)
            is Effect.Compressor -> p = p.copy(compThresholdDb = e.thresholdDb, compRatio = e.ratio)
            is Effect.Limiter -> p = p.copy(limiterCeilingDb = e.ceilingDb)
            is Effect.Gain -> { /* not part of track params */ }
            is Effect.TimeStretch -> { /* not part of track params */ }
            is Effect.Equalizer -> {
                val bass = e.gainsDb.getOrNull(e.frequenciesHz.indexOfFirst { it < 300.0 }) ?: 0.0
                val mid = e.gainsDb.getOrNull(e.frequenciesHz.indexOfFirst { it in 300.0..3000.0 }) ?: 0.0
                val treble = e.gainsDb.getOrNull(e.frequenciesHz.indexOfFirst { it > 3000.0 }) ?: 0.0
                p = p.copy(eqBassDb = bass, eqMidDb = mid, eqTrebleDb = treble)
            }
        }
    }
    return p
}

data class EffectPreset(val name: String, val params: ChainParams)

/** Ready-made track chains for the Mixer preset chips. */
object EffectPresets {
    val clean = EffectPreset("Clean", ChainParams())
    val vocal = EffectPreset(
        "Vocal",
        ChainParams(
            reverbWet = 0.18f, reverbDecay = 1.2f,
            compThresholdDb = -18.0, compRatio = 3.0,
            limiterCeilingDb = -1.0,
            eqBassDb = -1.5, eqMidDb = 2.5, eqTrebleDb = 1.5,
        ),
    )
    val guitar = EffectPreset(
        "Guitar",
        ChainParams(
            reverbWet = 0.12f, reverbDecay = 1.5f,
            compThresholdDb = -15.0, compRatio = 2.5,
            limiterCeilingDb = -1.0,
            eqBassDb = 1.0, eqMidDb = 2.0, eqTrebleDb = 2.0,
        ),
    )
    val drums = EffectPreset(
        "Drums",
        ChainParams(
            compThresholdDb = -12.0, compRatio = 4.0,
            limiterCeilingDb = -0.5,
            eqBassDb = 3.0, eqMidDb = -1.0, eqTrebleDb = 2.0,
        ),
    )
    val bass = EffectPreset(
        "Bass",
        ChainParams(
            compThresholdDb = -16.0, compRatio = 3.0,
            limiterCeilingDb = -1.0,
            eqBassDb = 4.0, eqMidDb = 0.0, eqTrebleDb = -1.0,
        ),
    )

    fun all(): List<EffectPreset> = listOf(clean, vocal, guitar, drums, bass)
}
