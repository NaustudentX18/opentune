package app.opentune.studio.audio.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class DspTest {

    private fun sine(freq: Double, rate: Int, samples: Int, amp: Double = 8000.0): ShortArray =
        ShortArray(samples) { i -> (amp * sin(2.0 * PI * freq * i / rate)).toInt().toShort() }

    private fun rms(s: ShortArray, from: Int = 0, to: Int = s.size): Double {
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += s[i].toDouble() * s[i].toDouble()
        return sqrt(sum / (to - from))
    }

    /** Goertzel magnitude at one frequency (no normalization needed for comparisons). */
    private fun goertzel(s: ShortArray, rate: Int, freq: Double): Double {
        val w = 2.0 * PI * freq / rate
        val coef = 2.0 * kotlin.math.cos(w)
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0
        for (v in s) {
            s0 = v + coef * s1 - s2
            s2 = s1; s1 = s0
        }
        return sqrt(s1 * s1 + s2 * s2 - coef * s1 * s2)
    }

    private fun dominantFreq(s: ShortArray, rate: Int, from: Int, to: Int, step: Int = 10): Int {
        var bestF = from
        var best = -1.0
        var f = from
        while (f <= to) {
            val m = goertzel(s, rate, f.toDouble())
            if (m > best) { best = m; bestF = f }
            f += step
        }
        return bestF
    }

    @Test
    fun `empty chain returns input`() {
        val input = shortArrayOf(1, 2, 3)
        assertThat(Dsp.applyChain(input, 44100, EffectChain.EMPTY)).isSameInstanceAs(input)
    }

    @Test
    fun `resample identity`() {
        val input = shortArrayOf(1, 2, 3, 4, 5)
        assertThat(Dsp.resample(input, 44100, 44100)).isSameInstanceAs(input)
    }

    @Test
    fun `time stretch factor 1 is transparent`() {
        val input = shortArrayOf(1, 2, 3, 4, 5)
        assertThat(Dsp.timeStretch(input, 1.0)).isSameInstanceAs(input)
    }

    @Test
    fun `time stretch factor 2 doubles length and preserves pitch`() {
        val rate = 44100
        val n = 22050
        val input = sine(440.0, rate, n)
        val out = Dsp.timeStretch(input, 2.0)
        assertThat(out.size.toDouble()).isWithin(n.toDouble() * 0.02).of(n * 2.0)
        val freq = dominantFreq(out, rate, 300, 600, 10)
        assertThat(freq).isAtLeast(420)
        assertThat(freq).isAtMost(460)
    }

    @Test
    fun `time stretch factor half shortens and preserves pitch`() {
        val rate = 44100
        val n = 22050
        val out = Dsp.timeStretch(sine(440.0, rate, n), 0.5)
        assertThat(out.size.toDouble()).isWithin(n.toDouble() * 0.03).of(n / 2.0)
        val freq = dominantFreq(out, rate, 300, 600, 10)
        assertThat(freq).isAtLeast(420)
        assertThat(freq).isAtMost(460)
    }

    @Test
    fun `pitch shift up 12 semitones doubles frequency and preserves length`() {
        val rate = 44100
        val n = 22050
        val out = Dsp.pitchShift(sine(440.0, rate, n), rate, 12.0)
        assertThat(out.size.toDouble()).isWithin(n.toDouble() * 0.08).of(n.toDouble())
        val freq = dominantFreq(out, rate, 600, 1200, 20)
        assertThat(freq).isAtLeast(840)
        assertThat(freq).isAtMost(920)
    }

    @Test
    fun `pitch shift down 12 semitones halves frequency and preserves length`() {
        val rate = 44100
        val n = 22050
        val out = Dsp.pitchShift(sine(440.0, rate, n), rate, -12.0)
        assertThat(out.size.toDouble()).isWithin(n.toDouble() * 0.08).of(n.toDouble())
        val freq = dominantFreq(out, rate, 150, 350, 10)
        assertThat(freq).isAtLeast(180)
        assertThat(freq).isAtMost(260)
        // 440 up by 12 then down by 12 should come back near 440
        val roundTrip = Dsp.pitchShift(out, rate, 12.0)
        val back = dominantFreq(roundTrip, rate, 300, 600, 10)
        assertThat(back).isAtLeast(420)
        assertThat(back).isAtMost(460)
    }

    @Test
    fun `pitch shift zero is transparent`() {
        val input = shortArrayOf(1, 2, 3, 4, 5)
        assertThat(Dsp.pitchShift(input, 44100, 0.0)).isSameInstanceAs(input)
    }

    @Test
    fun `reverb wet zero is transparent`() {
        val input = sine(440.0, 44100, 2000)
        assertThat(Dsp.reverb(input, 44100, 0f, 1.0f)).isSameInstanceAs(input)
    }

    @Test
    fun `reverb creates a decaying tail without clipping`() {
        val rate = 44100
        val burst = 2205 // 50 ms
        val total = 22050 // 500 ms
        val input = ShortArray(total) { i -> if (i < burst) (8000.0 * sin(2.0 * PI * 1000 * i / rate)).toInt().toShort() else 0 }
        val out = Dsp.reverb(input, rate, 0.6f, 1.0f)
        assertThat(out.size).isEqualTo(total)
        val tailEarly = rms(out, burst + 4410, burst + 8820)
        val tailLate = rms(out, total - 4410, total)
        assertThat(tailEarly).isGreaterThan(10.0)
        assertThat(tailEarly).isGreaterThan(tailLate)
        // no hard clipping on a moderate input
        assertThat(out.all { abs(it.toInt()) < 32767 }).isTrue()
    }

    @Test
    fun `compressor ratio 1 is transparent`() {
        val input = sine(440.0, 44100, 4000, 20000.0)
        assertThat(Dsp.compress(input, 44100, Effect.Compressor(-12.0, 1.0, 10.0, 100.0))).isEqualTo(input)
    }

    @Test
    fun `compressor leaves quiet material bit-exact`() {
        val input = shortArrayOf(0, 10, -20, 30, -5, 0, 7)
        val out = Dsp.compress(input, 44100, Effect.Compressor(-6.0, 4.0, 5.0, 100.0))
        assertThat(out).isEqualTo(input)
    }

    @Test
    fun `compressor attenuates loud sustained material`() {
        val input = sine(440.0, 44100, 8820, 30000.0) // 200 ms
        val out = Dsp.compress(input, 44100, Effect.Compressor(-12.0, 4.0, 1.0, 100.0))
        // The first millisecond is the attack transient; measure steady state
        // after 100 ms.
        val inPeak = input.copyOfRange(4410, 8820).maxOf { abs(it.toInt()) }
        val outPeak = out.copyOfRange(4410, 8820).maxOf { abs(it.toInt()) }
        assertThat(outPeak).isLessThan((inPeak * 0.6).toInt())
        assertThat(outPeak).isGreaterThan((inPeak * 0.25).toInt())
        // steady-state peak should land near threshold + (inDb-threshold)/ratio
        val inDb = 20 * kotlin.math.log10(inPeak / 32768.0)
        val expectDb = -12.0 + (inDb + 12.0) / 4.0
        val actualDb = 20 * kotlin.math.log10(outPeak / 32768.0)
        assertThat(actualDb).isWithin(2.5).of(expectDb)
    }

    @Test
    fun `compressor attack shapes the transient`() {
        val input = shortArrayOf(30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000)
        val fast = Dsp.compress(input, 44100, Effect.Compressor(-12.0, 4.0, 0.0, 100.0))
        val slow = Dsp.compress(input, 44100, Effect.Compressor(-12.0, 4.0, 50.0, 100.0))
        assertThat(abs(fast[0].toInt())).isLessThan(abs(slow[0].toInt()))
        assertThat(abs(fast[0].toInt())).isLessThan(abs(input[0].toInt()))
    }

    @Test
    fun `limiter 0 dB is transparent including min short`() {
        val input = shortArrayOf(0, 1000, -2000, 5000, -5000, 32767, -32768)
        assertThat(Dsp.limit(input, 0.0)).isEqualTo(input)
    }

    @Test
    fun `limiter caps peaks at ceiling`() {
        val rate = 44100
        val input = sine(440.0, rate, 4410, 32767.0)
        val out = Dsp.limit(input, -6.0)
        val ceiling = 10.0.pow(-6.0 / 20.0) * 32768.0
        assertThat(out.all { abs(it.toDouble()) <= ceiling + 1.0 }).isTrue()
        assertThat(out.maxOf { abs(it.toInt()) }).isLessThan(input.maxOf { abs(it.toInt()) })
    }

    @Test
    fun `equalizer boost and cut 1k sine`() {
        val rate = 44100
        val input = sine(1000.0, rate, 22050, 6000.0)
        val boosted = Dsp.equalize(input, rate, Effect.Equalizer(listOf(6.0), listOf(1000.0), listOf(0.707)))
        val cut = Dsp.equalize(input, rate, Effect.Equalizer(listOf(-6.0), listOf(1000.0), listOf(0.707)))
        assertThat(rms(boosted)).isGreaterThan(rms(input) * 1.5)
        assertThat(rms(cut)).isLessThan(rms(input) * 0.7)
    }

    @Test
    fun `equalizer zero gain is transparent`() {
        val input = sine(1000.0, 44100, 2000, 6000.0)
        assertThat(Dsp.equalize(input, 44100, Effect.Equalizer(listOf(0.0), listOf(1000.0), listOf(0.707)))).isSameInstanceAs(input)
    }

    @Test
    fun `gain scales linearly`() {
        val input = shortArrayOf(1000, -2000, 4000)
        val out = Dsp.gain(input, 6.0)
        assertThat(out[0].toInt()).isEqualTo(1995)
        assertThat(out[1].toInt()).isEqualTo(-3991)
        assertThat(Dsp.gain(input, 0.0)).isSameInstanceAs(input)
    }

    @Test
    fun `mix center pan and stereo layout`() {
        val one = sine(440.0, 44100, 1000, 10000.0)
        val out = Dsp.mix(listOf(MixTrack(one, 44100, 1)), 44100)
        assertThat(out.size).isEqualTo(2000)
        // constant-power center ≈ 0.7071
        val leftPeak = (0 until 1000).maxOf { abs(out[it * 2].toInt()) }
        val rightPeak = (0 until 1000).maxOf { abs(out[it * 2 + 1].toInt()) }
        assertThat(leftPeak).isWithin(120).of(7071)
        assertThat(rightPeak).isEqualTo(leftPeak)
    }

    @Test
    fun `mix pan hard left zeroes right channel`() {
        val one = sine(440.0, 44100, 1000, 10000.0)
        val out = Dsp.mix(listOf(MixTrack(one, 44100, 1, pan = -1.0)), 44100)
        val rightPeak = (0 until 1000).maxOf { abs(out[it * 2 + 1].toInt()) }
        val leftPeak = (0 until 1000).maxOf { abs(out[it * 2].toInt()) }
        assertThat(rightPeak).isEqualTo(0)
        assertThat(leftPeak).isWithin(120).of(10000)
    }

    @Test
    fun `mix mute excludes and solo isolates`() {
        val a = sine(440.0, 44100, 1000, 10000.0)
        val b = sine(440.0, 44100, 1000, 20000.0)
        val muted = Dsp.mix(
            listOf(MixTrack(a, 44100, 1, muted = true), MixTrack(b, 44100, 1)),
            44100,
        )
        val onlyB = Dsp.mix(listOf(MixTrack(b, 44100, 1)), 44100)
        assertThat(muted).isEqualTo(onlyB)

        val solo = Dsp.mix(
            listOf(MixTrack(a, 44100, 1), MixTrack(b, 44100, 1, solo = true)),
            44100,
        )
        assertThat(solo).isEqualTo(onlyB)
    }

    @Test
    fun `mix gain reduces amplitude`() {
        val a = sine(440.0, 44100, 1000, 10000.0)
        val base = Dsp.mix(listOf(MixTrack(a, 44100, 1)), 44100)
        val quiet = Dsp.mix(listOf(MixTrack(a, 44100, 1, gainDb = -6.0)), 44100)
        val basePeak = base.maxOf { abs(it.toInt()) }
        val quietPeak = quiet.maxOf { abs(it.toInt()) }
        assertThat(quietPeak.toDouble()).isWithin(basePeak * 0.02).of(basePeak * 0.5012)
    }

    @Test
    fun `mix applies track chain before mixing`() {
        val a = sine(440.0, 44100, 1000, 20000.0)
        val out = Dsp.mix(
            listOf(MixTrack(a, 44100, 1, chain = EffectChain(listOf(Effect.Limiter(-12.0))))),
            44100,
        )
        val ceiling = 10.0.pow(-12.0 / 20.0) * 32768.0 * 0.7071
        assertThat(out.maxOf { abs(it.toInt()) }.toDouble()).isLessThan(ceiling + 50)
    }

    @Test
    fun `mix applies master chain to stereo output`() {
        val a = sine(440.0, 44100, 1000, 24000.0)
        val b = sine(440.0, 44100, 1000, 24000.0)
        val out = Dsp.mix(
            listOf(MixTrack(a, 44100, 1), MixTrack(b, 44100, 1)),
            44100,
            EffectChain(listOf(Effect.Limiter(-6.0))),
        )
        val ceiling = 10.0.pow(-6.0 / 20.0) * 32768.0
        assertThat(out.all { abs(it.toDouble()) <= ceiling + 1.0 }).isTrue()
    }

    @Test
    fun `mix resamples input rate and downmixes stereo`() {
        val stereo = shortArrayOf(1000, 3000, 1000, 3000) // 2 frames, avg 2000
        val out = Dsp.mix(listOf(MixTrack(stereo, 22050, 2)), 44100)
        // resampled 2 frames → 4 frames stereo
        assertThat(out.size).isEqualTo(8)
    }

    @Test
    fun `peaks normalized and zero for silence`() {
        val silent = ShortArray(1000)
        assertThat(Dsp.peaks(silent, 1, 10)).isEqualTo(FloatArray(10))
        val ramp = ShortArray(1000) { i -> ((i * 32767) / 999).toShort() }
        val peaks = Dsp.peaks(ramp, 1, 10)
        assertThat(peaks.size).isEqualTo(10)
        assertThat(peaks.max()).isWithin(0.001f).of(1f)
        assertThat(peaks[0]).isLessThan(peaks[9])
        assertThat(Dsp.peaks(ramp, 1, 0)).isEmpty()
    }

    @Test
    fun `wav round-trips mono and stereo with correct headers`() {
        val dir = Files.createTempDirectory("opentune-dsp").toFile()
        try {
            val mono = shortArrayOf(0, 100, -100, 32767, -32768)
            val f1 = File(dir, "mono.wav")
            Dsp.writeWav(f1, mono, 44100, 1)
            val r1 = Dsp.readWav(f1)
            assertThat(r1.samples).isEqualTo(mono)
            assertThat(r1.sampleRate).isEqualTo(44100)
            assertThat(r1.channels).isEqualTo(1)
            assertThat(Dsp.wavSampleRate(f1)).isEqualTo(44100)
            assertThat(Dsp.wavChannels(f1)).isEqualTo(1)
            assertThat(Dsp.wavDataOffset(f1)).isEqualTo(44L)
            assertThat(Dsp.wavDataLength(f1)).isEqualTo(mono.size * 2)

            val stereo = shortArrayOf(1, 2, 3, 4, 5, 6)
            val f2 = File(dir, "stereo.wav")
            Dsp.writeWav(f2, stereo, 48000, 2)
            val r2 = Dsp.readWav(f2)
            assertThat(r2.samples).isEqualTo(stereo)
            assertThat(r2.sampleRate).isEqualTo(48000)
            assertThat(r2.channels).isEqualTo(2)
            assertThat(Dsp.wavChannels(f2)).isEqualTo(2)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `readWav rejects non-RIFF`() {
        val dir = Files.createTempDirectory("opentune-dsp").toFile()
        try {
            val f = File(dir, "bad.wav")
            f.writeText("not a wav file at all")
            val threw = try { Dsp.readWav(f); false } catch (_: IllegalArgumentException) { true }
            assertThat(threw).isTrue()
        } finally {
            dir.deleteRecursively()
        }
    }
}
