package app.opentune.studio.audio.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RendererStreamingTest {

    private fun tempDir(): File = Files.createTempDirectory("opentune-stream").toFile()

    private fun assertPeaksMatch(actual: FloatArray, expected: FloatArray) {
        assertThat(actual.size).isEqualTo(expected.size)
        for (i in actual.indices) {
            assertThat(actual[i]).isWithin(1.0e-6f).of(expected[i])
        }
    }

    @Test
    fun `streaming peaks match Dsp peaks on mono random data`() {
        val dir = tempDir()
        try {
            val frames = 20_000
            val samples = ShortArray(frames) { i ->
                ((i * 1103515245 + 12345) ushr 16).toShort()
            }
            val file = File(dir, "mono.wav")
            Dsp.writeWav(file, samples, 44100, 1)
            assertPeaksMatch(Renderer.peaks(file, 160), Dsp.peaks(samples, 1, 160))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `streaming peaks match Dsp peaks on stereo random data`() {
        val dir = tempDir()
        try {
            val frames = 8_000
            val samples = ShortArray(frames * 2) { i ->
                ((i * 1664525 + 1013904223) ushr 16).toShort()
            }
            val file = File(dir, "stereo.wav")
            Dsp.writeWav(file, samples, 44100, 2)
            assertPeaksMatch(Renderer.peaks(file, 160), Dsp.peaks(samples, 2, 160))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `short wav peaks match Dsp peaks when buckets overlap frames`() {
        val dir = tempDir()
        try {
            val samples = ShortArray(30) { i -> (i * 1000 - 8000).toShort() }
            val file = File(dir, "short.wav")
            Dsp.writeWav(file, samples, 44100, 1)
            assertPeaksMatch(Renderer.peaks(file, 160), Dsp.peaks(samples, 1, 160))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `empty wav peaks are zeros`() {
        val dir = tempDir()
        try {
            val file = File(dir, "empty.wav")
            Dsp.writeWav(file, ShortArray(0), 44100, 1)
            val peaks = Renderer.peaks(file, 160)
            assertThat(peaks.size).isEqualTo(160)
            assertThat(peaks.all { it == 0f }).isTrue()
            assertPeaksMatch(peaks, Dsp.peaks(ShortArray(0), 1, 160))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `sixty second wav peaks match Dsp peaks quickly`() {
        val dir = tempDir()
        try {
            val frames = 44100 * 60
            val samples = ShortArray(frames) { i ->
                val phase = i % 1000
                (phase * 30 - 15000).toShort()
            }
            val file = File(dir, "minute.wav")
            Dsp.writeWav(file, samples, 44100, 1)
            val started = System.nanoTime()
            val peaks = Renderer.peaks(file, 160)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            assertThat(elapsedMs).isLessThan(20_000L)
            assertPeaksMatch(peaks, Dsp.peaks(samples, 1, 160))
            assertThat(peaks.max()).isWithin(1.0e-6f).of(15000f / 32768f)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix progress is monotonic and ends at 1`() {
        val dir = tempDir()
        try {
            val src = File(dir, "a.wav")
            Dsp.writeWav(src, ShortArray(8_000) { 4000 }, 44100, 1)
            val out = File(dir, "mix.wav")
            val progress = ArrayList<Float>()
            Renderer.renderMix(
                listOf(MixInput(src)),
                master = null,
                output = out,
                onProgress = { progress.add(it) },
            )
            assertThat(progress).isNotEmpty()
            assertThat(progress.first()).isAtLeast(0f)
            assertThat(progress.last()).isEqualTo(1f)
            for (i in 1 until progress.size) {
                assertThat(progress[i]).isAtLeast(progress[i - 1])
            }
            assertThat(out.isFile).isTrue()
            assertThat(File(out.path + ".part").exists()).isFalse()
            val wav = Dsp.readWav(out)
            assertThat(wav.channels).isEqualTo(2)
            assertThat(wav.samples.size).isEqualTo(16_000)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cancel before start throws and leaves no files`() {
        val dir = tempDir()
        try {
            val src = File(dir, "a.wav")
            Dsp.writeWav(src, ShortArray(4_000) { 1000 }, 44100, 1)
            val out = File(dir, "mix.wav")
            val threw = try {
                Renderer.renderMix(
                    listOf(MixInput(src)),
                    master = null,
                    output = out,
                    cancel = { true },
                )
                false
            } catch (e: Renderer.CancelledException) {
                true
            }
            assertThat(threw).isTrue()
            assertThat(out.exists()).isFalse()
            assertThat(File(out.path + ".part").exists()).isFalse()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cancel mid render throws and leaves no files`() {
        val dir = tempDir()
        try {
            val src = File(dir, "long.wav")
            Dsp.writeWav(src, ShortArray(200_000) { 2000 }, 44100, 1)
            val out = File(dir, "mix.wav")
            var started = false
            val threw = try {
                Renderer.renderMix(
                    listOf(MixInput(src)),
                    master = null,
                    output = out,
                    onProgress = { p -> if (p >= 0.4f) started = true },
                    cancel = { started },
                )
                false
            } catch (e: Renderer.CancelledException) {
                true
            }
            assertThat(threw).isTrue()
            assertThat(started).isTrue()
            assertThat(out.exists()).isFalse()
            assertThat(File(out.path + ".part").exists()).isFalse()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `renderMix failure leaves no output or part`() {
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
            assertThat(out.exists()).isFalse()
            assertThat(File(out.path + ".part").exists()).isFalse()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `estimatedMixBytes is three times readable pcm`() {
        val dir = tempDir()
        try {
            val src = File(dir, "a.wav")
            val samples = ShortArray(1000) { 1 }
            Dsp.writeWav(src, samples, 44100, 1)
            val data = Dsp.wavDataLength(src).toLong()
            assertThat(Renderer.estimatedMixBytes(listOf(MixInput(src), MixInput(File(dir, "nope.wav")))))
                .isEqualTo(data * 3L)
            assertThat(data).isEqualTo(samples.size * 2L)
        } finally {
            dir.deleteRecursively()
        }
    }
}
