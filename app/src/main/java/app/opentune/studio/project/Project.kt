package app.opentune.studio.project

import app.opentune.studio.audio.core.EQ_BAND_FREQS
import app.opentune.studio.audio.core.EQ_BAND_Q
import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import app.opentune.studio.audio.core.MixInput
import java.io.File
import java.util.UUID

/** Map a project track to a [MixInput] for [app.opentune.studio.audio.core.Renderer]. */
fun ProjectTrack.toMixInput(): MixInput = MixInput(
    file = File(sourceFile),
    gainDb = gainDb,
    pan = pan,
    muted = muted,
    solo = solo,
    chain = chain,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    fadeInMs = fadeInMs,
    fadeOutMs = fadeOutMs,
    offsetMs = offsetMs,
    normalize = normalize,
)

/** One take in a project: source WAV plus its non-destructive mix settings. */
data class ProjectTrack(
    val id: String,
    val name: String,
    val sourceFile: String,
    val gainDb: Double = 0.0,
    val pan: Double = 0.0,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val chain: EffectChain = EffectChain(emptyList()),
    val imported: Boolean = false,
    // v3 non-destructive edit fields (all defaults reproduce v2 behavior).
    val trimStartMs: Long = 0,
    val trimEndMs: Long = 0,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val offsetMs: Long = 0,
    val normalize: Boolean = false,
) {
    val fileName: String get() = File(sourceFile).name

    companion object {
        fun newId(): String = UUID.randomUUID().toString().take(8)
    }
}

/**
 * Master bus settings. [toChain] returns null when bypassed. The chain is
 * applied at mixdown/export time (never destructively to takes).
 */
data class MasterSettings(
    val enabled: Boolean = true,
    val compThresholdDb: Double = -12.0,
    val compRatio: Double = 2.0,
    val limiterCeilingDb: Double = -1.0,
    val eqBassDb: Double = 0.0,
    val eqMidDb: Double = 0.0,
    val eqTrebleDb: Double = 0.0,
    val outputGainDb: Double = 0.0,
) {
    fun toChain(): EffectChain? {
        if (!enabled) return null
        val fx = mutableListOf<Effect>()
        if (eqBassDb != 0.0 || eqMidDb != 0.0 || eqTrebleDb != 0.0) {
            fx.add(Effect.Equalizer(listOf(eqBassDb, eqMidDb, eqTrebleDb), EQ_BAND_FREQS, EQ_BAND_Q))
        }
        if (compRatio > 1.0) {
            fx.add(Effect.Compressor(compThresholdDb, compRatio, 10.0, 150.0))
        }
        if (outputGainDb != 0.0) fx.add(Effect.Gain(outputGainDb))
        if (limiterCeilingDb < 0.0) fx.add(Effect.Limiter(limiterCeilingDb))
        return EffectChain(fx)
    }
}

data class MasterPreset(val name: String, val settings: MasterSettings)

object MasterPresets {
    val balanced = MasterPreset("Balanced", MasterSettings())
    val warm = MasterPreset(
        "Warm",
        MasterSettings(
            compThresholdDb = -14.0, compRatio = 2.0, limiterCeilingDb = -1.0,
            eqBassDb = 2.5, eqMidDb = -0.5, eqTrebleDb = -1.5, outputGainDb = 1.0,
        ),
    )
    val bright = MasterPreset(
        "Bright",
        MasterSettings(
            compThresholdDb = -12.0, compRatio = 2.0, limiterCeilingDb = -1.0,
            eqBassDb = -0.5, eqMidDb = 0.5, eqTrebleDb = 2.5, outputGainDb = 0.5,
        ),
    )
    val loud = MasterPreset(
        "Loud",
        MasterSettings(
            compThresholdDb = -16.0, compRatio = 4.0, limiterCeilingDb = -0.5,
            eqBassDb = 1.5, eqMidDb = 1.0, eqTrebleDb = 1.5, outputGainDb = 3.0,
        ),
    )
    val bypass = MasterPreset("Bypass", MasterSettings(enabled = false))

    fun all(): List<MasterPreset> = listOf(balanced, warm, bright, loud, bypass)
}

/** A saved project: named track list + master bus + project sample rate. */
data class Project(
    val name: String,
    val tracks: List<ProjectTrack>,
    val master: MasterSettings = MasterSettings(),
    val sampleRate: Int = 44100,
    /** Absolute path of the project file this session is bound to (autosave metadata). */
    val projectFile: String? = null,
) {
    companion object {
        const val CURRENT_VERSION = 3
    }
}
