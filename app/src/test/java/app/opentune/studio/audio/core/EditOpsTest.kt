package app.opentune.studio.audio.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class EditOpsTest {

    private fun ramp(n: Int, channels: Int = 1): ShortArray {
        val out = ShortArray(n * channels)
        for (f in 0 until n) {
            val v = (1000 + f).toShort()
            for (c in 0 until channels) out[f * channels + c] = v
        }
        return out
    }

    @Test
    fun `trim mono exact frame count`() {
        val samples = ramp(1000)
        val out = EditOps.trim(samples, 1, 100, 600, 1000)
        assertThat(out.size).isEqualTo(500)
        assertThat(out[0]).isEqualTo(1100)
        assertThat(out.last()).isEqualTo(1599)
    }

    @Test
    fun `trim stereo keeps both channels and exact frames`() {
        val samples = ramp(100, 2)
        val out = EditOps.trim(samples, 2, 10, 40, 1000)
        assertThat(out.size).isEqualTo(60)
        assertThat(out[0]).isEqualTo(1010.toShort())
        assertThat(out[1]).isEqualTo(1010.toShort())
    }

    @Test
    fun `trim endMs zero means full file`() {
        val samples = ramp(80)
        val out = EditOps.trim(samples, 1, 20, 0, 1000)
        assertThat(out.size).isEqualTo(60)
        assertThat(out[0]).isEqualTo(1020.toShort())
    }

    @Test
    fun `trim clamps and returns empty when inverted`() {
        val samples = ramp(50)
        val clamped = EditOps.trim(samples, 1, -100, 10_000, 1000)
        assertThat(clamped.size).isEqualTo(50)
        val empty = EditOps.trim(samples, 1, 40, 10, 1000)
        assertThat(empty.size).isEqualTo(0)
        val pastEnd = EditOps.trim(samples, 1, 50, 0, 1000)
        assertThat(pastEnd.size).isEqualTo(0)
    }

    @Test
    fun `fade in starts near zero and rises`() {
        val samples = ShortArray(1000) { 10000 }
        val out = EditOps.fade(samples, 1, 1000, fadeInMs = 100, fadeOutMs = 0)
        assertThat(out[0]).isEqualTo(0)
        assertThat(out[99].toInt()).isLessThan(10000)
        assertThat(out[99].toInt()).isGreaterThan(out[50].toInt())
        assertThat(out[100]).isEqualTo(10000)
        for (i in 1 until 100) assertThat(out[i].toInt()).isAtLeast(out[i - 1].toInt())
    }

    @Test
    fun `fade out ends at zero and falls`() {
        val samples = ShortArray(1000) { 10000 }
        val out = EditOps.fade(samples, 1, 1000, fadeInMs = 0, fadeOutMs = 100)
        assertThat(out[899]).isEqualTo(10000)
        assertThat(out[900].toInt()).isLessThan(10000)
        assertThat(out.last()).isEqualTo(0)
        for (i in 901 until 1000) assertThat(out[i].toInt()).isAtMost(out[i - 1].toInt())
    }

    @Test
    fun `fade no-op returns same instance`() {
        val samples = ShortArray(16) { 7 }
        assertThat(EditOps.fade(samples, 1, 44100, 0, 0)).isSameInstanceAs(samples)
        assertThat(EditOps.fade(samples, 1, 44100, -5, -1)).isSameInstanceAs(samples)
    }

    @Test
    fun `fade stereo applies the same gain to both channels`() {
        val samples = ShortArray(200) { 8000 }
        val out = EditOps.fade(samples, 2, 1000, fadeInMs = 10, fadeOutMs = 0)
        assertThat(out[0]).isEqualTo(0)
        assertThat(out[1]).isEqualTo(0)
        assertThat(out[2]).isEqualTo(out[3])
        assertThat(out[20]).isEqualTo(8000)
    }

    @Test
    fun `normalize hits target and clamps full-scale silence`() {
        val quiet = ShortArray(8) { if (it % 2 == 0) 1000 else -1000 }
        val target = 10.0.pow(EditOps.NORMALIZE_TARGET_DB / 20.0) * 32768.0
        val out = EditOps.normalize(quiet)
        val peak = out.maxOf { abs(it.toInt()) }
        assertThat(peak.toDouble()).isWithin(2.0).of(target)
        val silence = ShortArray(4)
        assertThat(EditOps.normalize(silence)).isSameInstanceAs(silence)
        val hot = shortArrayOf(32767, -32768, 0)
        val limited = EditOps.normalize(hot, targetPeakDb = -6.0)
        val ceiling = 10.0.pow(-6.0 / 20.0) * 32768.0
        assertThat(limited.maxOf { abs(it.toInt()) }.toDouble()).isAtMost(ceiling + 1.0)
    }

    @Test
    fun `applyTrackEdits runs trim then fade then normalize`() {
        val samples = ShortArray(1000) { 2000 }
        val out = EditOps.applyTrackEdits(
            samples,
            channels = 1,
            rate = 1000,
            trimStartMs = 100,
            trimEndMs = 500,
            fadeInMs = 50,
            fadeOutMs = 0,
            normalize = true,
        )
        assertThat(out.size).isEqualTo(400)
        assertThat(out[0]).isEqualTo(0)
        val target = 10.0.pow(EditOps.NORMALIZE_TARGET_DB / 20.0) * 32768.0
        assertThat(out.maxOf { abs(it.toInt()) }.toDouble()).isWithin(2.0).of(target)
        assertThat(out[49].toInt()).isLessThan(out[50].toInt())
    }
}
