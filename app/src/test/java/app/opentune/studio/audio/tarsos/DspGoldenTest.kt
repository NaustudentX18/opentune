package app.opentune.studio.audio.tarsos

import app.opentune.studio.audio.core.Effect
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Golden-file DSP tests (v0.3 attack item 3): known input → known output
 * for the effects that have an exact closed-form expectation. Guards the
 * compressor unit fix (threshold dBFS vs raw samples) and the limiter.
 */
class DspGoldenTest {

    /**
     * Compressor with ratio 1.0 must be transparent: every sample passes
     * through unchanged. This pins the threshold-unit fix — with the old
     * unscaled threshold even -90 dBFS material was compressed.
     */
    @Test
    fun `compressor with ratio 1 is transparent`() {
        val input = listOf<Short>(0, 1000, -2000, 5000, -5000, 32767, -32768)
        val out = TarsosEngine.compress(input, Effect.Compressor(-12.0, 1.0, 10.0, 100.0))
        assertThat(out).containsExactlyElementsIn(input).inOrder()
    }

    /**
     * Limiter at 0 dBFS (ceiling = full scale) must be transparent.
     */
    @Test
    fun `limiter at 0 dB is transparent`() {
        val input = listOf<Short>(0, 1000, -2000, 5000, -5000, 32767, -32768)
        val out = TarsosEngine.limit(input, 0.0)
        assertThat(out).containsExactlyElementsIn(input).inOrder()
    }

    /**
     * Limiter at -6 dBFS caps peaks: |out| <= ceiling for every sample,
     * and a full-scale sine is measurably reduced.
     */
    @Test
    fun `limiter at -6 dB caps peaks`() {
        val rate = 44100
        val n = rate / 10 // 100 ms
        val sine = (0 until n).map { i ->
            (32767.0 * sin(2.0 * PI * i / n)).toInt().toShort()
        }
        val out = TarsosEngine.limit(sine, -6.0)
        val ceiling = 10.0.pow(-6.0 / 20.0) * 32767.0
        assertThat(out.all { abs(it.toDouble()) <= ceiling + 1.0 }).isTrue()
        // And it actually attenuates: max output below max input.
        assertThat(out.maxOf { abs(it.toInt()) }).isLessThan(sine.maxOf { abs(it.toInt()) })
    }

    /**
     * Compressor with a real threshold reduces peaks above threshold:
     * max |out| < max |in| when input exceeds threshold.
     */
    @Test
    fun `compressor reduces peaks above threshold`() {
        val input = listOf<Short>(0, 20000, -25000, 30000, -1000)
        val out = TarsosEngine.compress(input, Effect.Compressor(-6.0, 4.0, 10.0, 100.0))
        assertThat(out.maxOf { abs(it.toInt()) }).isLessThan(input.maxOf { abs(it.toInt()) })
    }

    /**
     * Compressor below threshold leaves quiet material untouched
     * (envelope never exceeds threshold → gain 1.0).
     */
    @Test
    fun `compressor leaves material below threshold alone`() {
        val input = listOf<Short>(0, 10, -20, 30, -5)
        val out = TarsosEngine.compress(input, Effect.Compressor(-6.0, 4.0, 10.0, 100.0))
        assertThat(out).containsExactlyElementsIn(input).inOrder()
    }

    /**
     * Resample identity: fromRate == toRate returns the same samples.
     */
    @Test
    fun `resample identity`() {
        val input = listOf<Short>(1, 2, 3, 4, 5)
        assertThat(TarsosEngine.resample(input, 44100, 44100)).containsExactlyElementsIn(input).inOrder()
    }

    /**
     * TimeStretch factor 1.0 is transparent.
     */
    @Test
    fun `time stretch factor 1 is transparent`() {
        val input = listOf<Short>(1, 2, 3, 4, 5)
        assertThat(TarsosEngine.timeStretch(input, 1.0)).containsExactlyElementsIn(input).inOrder()
    }
}