package app.opentune.studio.audio.core

import app.opentune.studio.project.Project
import app.opentune.studio.project.ProjectStore
import app.opentune.studio.project.ProjectTrack
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EffectChainTest {
    @Test
    fun `empty chain has no effects`() {
        val chain = EffectChain(emptyList())
        assertThat(chain.effects).isEmpty()
    }

    @Test
    fun `chain preserves order`() {
        val a = Effect.PitchShift(2.0)
        val b = Effect.Reverb(0.5f, 1.0f)
        val chain = EffectChain(listOf(a, b))
        assertThat(chain.effects).containsExactly(a, b).inOrder()
    }

    @Test
    fun `pitch shift value is preserved`() {
        val e = Effect.PitchShift(-3.5)
        assertThat(e.semitones).isEqualTo(-3.5)
    }

    @Test
    fun `compressor params preserved`() {
        val c = Effect.Compressor(-12.0, 4.0, 10.0, 100.0)
        assertThat(c.thresholdDb).isEqualTo(-12.0)
        assertThat(c.ratio).isEqualTo(4.0)
    }

    @Test
    fun `project round-trips through JSON`() {
        val project = Project(
            "my session",
            listOf(
                ProjectTrack("t1", "take1.wav", "/data/take1.wav", chain = EffectChain(listOf(Effect.PitchShift(2.5), Effect.Reverb(0.4f, 1.2f)))),
                ProjectTrack("t2", "take2.wav", "/data/take2.wav", chain = EffectChain(listOf(Effect.Compressor(-18.0, 3.0, 5.0, 80.0), Effect.Limiter(-1.5)))),
                ProjectTrack("t3", "take3.wav", "/data/take3.wav", chain = EffectChain(listOf(Effect.TimeStretch(0.8), Effect.Equalizer(listOf(3.0, -2.0), listOf(200.0, 4000.0), listOf(0.707, 1.0))))),
            )
        )
        val tmp = java.io.File.createTempFile("project", ".json")
        try {
            ProjectStore.save(project, tmp)
            val loaded = ProjectStore.load(tmp)
            assertThat(loaded.name).isEqualTo("my session")
            assertThat(loaded.tracks).hasSize(3)
            assertThat(loaded.tracks[0].chain.effects).containsExactly(Effect.PitchShift(2.5), Effect.Reverb(0.4f, 1.2f)).inOrder()
            assertThat(loaded.tracks[1].chain.effects).containsExactly(Effect.Compressor(-18.0, 3.0, 5.0, 80.0), Effect.Limiter(-1.5)).inOrder()
            assertThat(loaded.tracks[2].chain.effects).containsExactly(Effect.TimeStretch(0.8), Effect.Equalizer(listOf(3.0, -2.0), listOf(200.0, 4000.0), listOf(0.707, 1.0))).inOrder()
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `empty project round-trips`() {
        val project = Project("empty", emptyList())
        val tmp = java.io.File.createTempFile("project", ".json")
        try {
            ProjectStore.save(project, tmp)
            val loaded = ProjectStore.load(tmp)
            assertThat(loaded.name).isEqualTo("empty")
            assertThat(loaded.tracks).isEmpty()
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `chain params round-trip through chain`() {
        val params = ChainParams(
            pitchSemitones = -3.0,
            reverbWet = 0.25f, reverbDecay = 1.4f,
            compThresholdDb = -18.0, compRatio = 3.5,
            limiterCeilingDb = -1.0,
            eqBassDb = 2.0, eqMidDb = -1.5, eqTrebleDb = 3.0,
        )
        assertThat(params.toChain().toParams()).isEqualTo(params)
    }

    @Test
    fun `presets all build non-empty chains except clean`() {
        for (preset in EffectPresets.all()) {
            val chain = preset.params.toChain()
            if (preset.name == "Clean") assertThat(chain.effects).isEmpty()
            else assertThat(chain.effects).isNotEmpty()
        }
    }
}
