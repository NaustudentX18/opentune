package app.opentune.studio.audio.core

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
}