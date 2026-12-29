package app.opentune.studio.audio.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class RendererTest {

    private fun tempDir(): File = Files.createTempDirectory("opentune-render").toFile()

    private fun sine(freq: Double, rate: Int, samples: Int, amp: Double = 10000.0): ShortArray =
        ShortArray(samples) { i -> (amp * sin(2.0 * PI * freq * i / rate)).roundToInt().toShort() }

    @Test
    fun `renderTrack applies chain to mono 44k wav`() {
        val dir = tempDir()
        try {
            val input = File(dir, "in.wav")
            val output = File(dir, "out.wav")
            Dsp.writeWav(input, sine(440.0, 44100, 4410, 10000.0), 44100, 1)
            Renderer.renderTrack(input, output, EffectChain(listOf(Effect.Gain(-6.0))))
            val wav = Dsp.readWav(output)
            assertThat(wav.sampleRate).isEqualTo(44100)
            assertThat(wav.channels).isEqualTo(1)
            assertThat(wav.samples.size).isEqualTo(4410)
            val peak = wav.samples.maxOf { abs(it.toInt()) }
            assertThat(peak.toDouble()).isWithin(260.0).of(10000 * 0.5012)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderTrack resamples to 44100`() {
        val dir = tempDir()
        try {
            val input = File(dir, "in.wav")
            val output = File(dir, "out.wav")
            Dsp.writeWav(input, sine(440.0, 22050, 2205, 8000.0), 22050, 1)
            Renderer.renderTrack(input, output, EffectChain.EMPTY)
            val wav = Dsp.readWav(output)
            assertThat(wav.sampleRate).isEqualTo(44100)
            assertThat(wav.samples.size).isEqualTo(4410)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix writes stereo and respects mute and solo`() {
        val dir = tempDir()
        try {
            val a = File(dir, "a.wav")
            val b = File(dir, "b.wav")
            Dsp.writeWav(a, sine(440.0, 44100, 2000, 10000.0), 44100, 1)
            Dsp.writeWav(b, sine(440.0, 44100, 2000, 20000.0), 44100, 1)
            val out = File(dir, "mix.wav")
            Renderer.renderMix(
                listOf(
                    MixInput(a, muted = true),
                    MixInput(b, pan = -1.0),
                ),
                master = null,
                output = out,
            )
            val wav = Dsp.readWav(out)
            assertThat(wav.channels).isEqualTo(2)
            assertThat(wav.sampleRate).isEqualTo(44100)
            assertThat(wav.samples.size).isEqualTo(4000)
            val extra = Dsp.wavSampleRate(out)
            assertThat(extra).isEqualTo(44100)
            val leftPeak = (0 until 2000).maxOf { abs(wav.samples[it * 2].toInt()) }
            val rightPeak = (0 until 2000).maxOf { abs(wav.samples[it * 2 + 1].toInt()) }
            assertThat(leftPeak).isWithin(200).of(20000)
            assertThat(rightPeak).isEqualTo(0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix applies master chain`() {
        val dir = tempDir()
        try {
            val a = File(dir, "a.wav")
            Dsp.writeWav(a, sine(440.0, 44100, 2000, 30000.0), 44100, 1)
            val out = File(dir, "mix.wav")
            Renderer.renderMix(
                listOf(MixInput(a)),
                master = EffectChain(listOf(Effect.Limiter(-6.0))),
                output = out,
            )
            val wav = Dsp.readWav(out)
            val ceiling = 10.0.pow(-6.0 / 20.0) * 32768.0
            assertThat(wav.samples.all { abs(it.toDouble()) <= ceiling + 1.0 }).isTrue()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix throws when nothing readable`() {
        val dir = tempDir()
        try {
            val out = File(dir, "mix.wav")
            val threw = try {
                Renderer.renderMix(listOf(MixInput(File(dir, "missing.wav"))), null, out)
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertThat(threw).isTrue()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `peaks and durationMs read headers`() {
        val dir = tempDir()
        try {
            val f = File(dir, "one-sec.wav")
            Dsp.writeWav(f, sine(440.0, 44100, 44100, 12000.0), 44100, 1)
            val peaks = Renderer.peaks(f, 80)
            assertThat(peaks.size).isEqualTo(80)
            assertThat(peaks.max()).isWithin(0.01f).of(12000f / 32768f)
            assertThat(Renderer.durationMs(f)).isEqualTo(1000L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderTrack applies trim fade and normalize`() {
        val dir = tempDir()
        try {
            val input = File(dir, "in.wav")
            val output = File(dir, "out.wav")
            Dsp.writeWav(input, ShortArray(44100) { 4000 }, 44100, 1)
            Renderer.renderTrack(
                input,
                output,
                EffectChain.EMPTY,
                trimStartMs = 0,
                trimEndMs = 500,
                fadeInMs = 10,
                fadeOutMs = 0,
                normalize = true,
            )
            val wav = Dsp.readWav(output)
            assertThat(wav.samples.size).isEqualTo(22050)
            assertThat(wav.samples[0]).isEqualTo(0)
            val target = 10.0.pow(EditOps.NORMALIZE_TARGET_DB / 20.0) * 32768.0
            assertThat(wav.samples.maxOf { abs(it.toInt()) }.toDouble()).isWithin(2.0).of(target)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix honors trim offset and normalize`() {
        val dir = tempDir()
        try {
            val trimmed = File(dir, "trim.wav")
            val shifted = File(dir, "shift.wav")
            val quiet = File(dir, "quiet.wav")
            Dsp.writeWav(trimmed, ShortArray(44100) { 8000 }, 44100, 1)
            Dsp.writeWav(shifted, ShortArray(1000) { 9000 }, 44100, 1)
            Dsp.writeWav(quiet, ShortArray(2000) { 1000 }, 44100, 1)

            val trimOut = File(dir, "trim-mix.wav")
            Renderer.renderMix(
                listOf(MixInput(trimmed, trimEndMs = 100)),
                master = null,
                output = trimOut,
            )
            val trimWav = Dsp.readWav(trimOut)
            assertThat(trimWav.samples.size).isEqualTo(4410 * 2)

            val shiftOut = File(dir, "shift-mix.wav")
            Renderer.renderMix(
                listOf(MixInput(shifted, offsetMs = 100)),
                master = null,
                output = shiftOut,
            )
            val shiftWav = Dsp.readWav(shiftOut)
            val pad = 4410
            assertThat(shiftWav.samples.size).isEqualTo((pad + 1000) * 2)
            assertThat((0 until pad * 2).all { shiftWav.samples[it].toInt() == 0 }).isTrue()
            assertThat(abs(shiftWav.samples[pad * 2].toInt())).isGreaterThan(0)

            val normOut = File(dir, "norm-mix.wav")
            Renderer.renderMix(
                listOf(MixInput(quiet, normalize = true)),
                master = null,
                output = normOut,
            )
            val normWav = Dsp.readWav(normOut)
            // Constant-power pan at center scales each channel by cos(45°) = 1/sqrt(2).
            val target = 10.0.pow(EditOps.NORMALIZE_TARGET_DB / 20.0) * 32768.0 / kotlin.math.sqrt(2.0)
            val peak = (0 until 2000).maxOf { abs(normWav.samples[it * 2].toInt()) }
            assertThat(peak.toDouble()).isWithin(2.0).of(target)
        } finally {
            dir.deleteRecursively()
        }
    }
}
