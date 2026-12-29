package app.opentune.studio.audio.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Decoded 16-bit PCM WAV; [samples] are interleaved when channels > 1. */
data class WavData(val samples: ShortArray, val sampleRate: Int, val channels: Int)

/** One decoded track with its mix settings for [Dsp.mix]. */
data class MixTrack(
    val samples: ShortArray,
    val sampleRate: Int,
    val channels: Int,
    val gainDb: Double = 0.0,
    val pan: Double = 0.0,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val chain: EffectChain = EffectChain(emptyList()),
    /** Placement delay in the mix; 0 keeps pre-v1.1 mixes bit-identical. */
    val offsetMs: Long = 0,
)

/**
 * Pure-Kotlin audio DSP (no Android imports): effects, stereo mixdown, WAV I/O
 * and waveform peaks. Everything is testable on the JVM.
 */
object Dsp {

    /** Thrown by [mix] when [mix]'s cancel lambda returns true. [Renderer] maps this to [Renderer.CancelledException]. */
    class MixCancelledException : RuntimeException("Mix cancelled")

    // ---------------------------------------------------------------- chains

    fun applyChain(samples: ShortArray, rate: Int, chain: EffectChain): ShortArray {
        var current = samples
        for (e in chain.effects) current = applyEffect(current, rate, e)
        return current
    }

    fun applyEffect(samples: ShortArray, rate: Int, effect: Effect): ShortArray = when (effect) {
        is Effect.PitchShift -> pitchShift(samples, rate, effect.semitones)
        is Effect.TimeStretch -> timeStretch(samples, effect.factor)
        is Effect.Reverb -> reverb(samples, rate, effect.wet, effect.decaySeconds)
        is Effect.Compressor -> compress(samples, rate, effect)
        is Effect.Equalizer -> equalize(samples, rate, effect)
        is Effect.Limiter -> limit(samples, effect.ceilingDb)
        is Effect.Gain -> gain(samples, effect.gainDb)
    }

    // ----------------------------------------------------------- pitch / time

    /**
     * WSOLA time stretch: output length ≈ round(N * factor), pitch preserved.
     * factor > 1 = longer/slower, < 1 = shorter/faster. factor == 1 identity.
     */
    fun timeStretch(samples: ShortArray, factor: Double): ShortArray {
        if (samples.isEmpty()) return samples
        val f = factor.coerceIn(0.25, 4.0)
        if (abs(f - 1.0) < 1e-9) return samples
        val n = samples.size
        val frame = 1024
        val hop = frame / 2
        val outLen = (n * f).roundToInt().coerceAtLeast(1)
        if (n < frame || outLen < frame) return resampleToLength(samples, outLen)

        val window = FloatArray(frame) { i -> (0.5 * (1.0 - cos(2.0 * PI * i / frame))).toFloat() }
        val out = FloatArray(outLen + frame)
        val searchRadius = 128
        val templateLen = frame - hop // 512
        val stride = 8
        var prevA = 0
        var outPos = 0
        var frameIdx = 0

        while (outPos < outLen) {
            val ideal = Math.round(outPos / f).toInt()
            var a = ideal.coerceIn(0, (n - frame).coerceAtLeast(0))
            if (frameIdx > 0 && n >= frame) {
                // Natural continuation of the previous frame: samples[prevA+hop .. +templateLen]
                val tplStart = (prevA + hop).coerceAtMost(n - 1)
                val tplLen = (templateLen).coerceAtMost(n - tplStart)
                if (tplLen > stride * 2) {
                    val lo = (ideal - searchRadius).coerceAtLeast(0)
                    val hi = (ideal + searchRadius).coerceAtMost((n - frame).coerceAtLeast(0))
                    var bestScore = Long.MIN_VALUE
                    var bestPos = a
                    var cand = lo
                    while (cand <= hi) {
                        var score = 0L
                        var k = 0
                        while (k < tplLen) {
                            score += samples[cand + k].toLong() * samples[tplStart + k].toLong()
                            k += stride
                        }
                        if (score > bestScore) { bestScore = score; bestPos = cand }
                        cand++
                    }
                    a = bestPos
                }
            }
            for (j in 0 until frame) {
                val srcIdx = a + j
                val s = if (srcIdx < n) samples[srcIdx].toFloat() else 0f
                out[outPos + j] += s * window[j]
            }
            prevA = a
            outPos += hop
            frameIdx++
        }
        return ShortArray(outLen) { i -> out[i].roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /**
     * Pitch shift by [semitones] preserving duration: stretch by r = 2^(s/12)
     * then speed up by r via rate reinterpretation.
     */
    fun pitchShift(samples: ShortArray, rate: Int, semitones: Double): ShortArray {
        if (samples.isEmpty() || abs(semitones) < 1e-9) return samples
        val r = 2.0.pow(semitones / 12.0)
        val stretched = timeStretch(samples, r)
        val targetRate = (rate / r).roundToInt().coerceAtLeast(1)
        return resample(stretched, rate, targetRate)
    }

    /**
     * Resample from [fromRate] to [toRate], preserving duration:
     * outLen = size * toRate / fromRate. Identity when rates are equal.
     */
    fun resample(samples: ShortArray, fromRate: Int, toRate: Int): ShortArray {
        if (fromRate == toRate || fromRate <= 0 || toRate <= 0 || samples.isEmpty()) return samples
        val ratio = fromRate.toDouble() / toRate
        val outLen = (samples.size / ratio).roundToInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        val last = samples.size - 1
        for (i in 0 until outLen) {
            val pos = i * ratio
            val lo = pos.toInt().coerceIn(0, last)
            val hi = (lo + 1).coerceAtMost(last)
            val frac = pos - lo
            out[i] = (samples[lo] * (1.0 - frac) + samples[hi] * frac)
                .roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun resampleToLength(samples: ShortArray, outLen: Int): ShortArray {
        if (samples.isEmpty() || outLen <= 0) return ShortArray(outLen.coerceAtLeast(0))
        if (samples.size == outLen) return samples.copyOf()
        val out = ShortArray(outLen)
        val last = samples.size - 1
        val step = samples.size.toDouble() / outLen
        for (i in 0 until outLen) {
            val pos = i * step
            val lo = pos.toInt().coerceIn(0, last)
            val hi = (lo + 1).coerceAtMost(last)
            val frac = pos - lo
            out[i] = (samples[lo] * (1.0 - frac) + samples[hi] * frac)
                .roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    // ------------------------------------------------------------- effects

    /** Schroeder reverb: 4 parallel feedback combs + 2 series allpasses. */
    fun reverb(samples: ShortArray, rate: Int, wet: Float, decaySeconds: Float): ShortArray {
        if (wet <= 0f || samples.isEmpty()) return samples
        val w = wet.coerceIn(0f, 1f)
        val rt60 = decaySeconds.coerceAtLeast(0.05f).toDouble()
        val combDelays = doubleArrayOf(29.7, 37.1, 41.1, 43.7)
        val combs = combDelays.map { ms ->
            val d = (ms / 1000.0 * rate).roundToInt().coerceAtLeast(1)
            val g = 10.0.pow(-3.0 * (d.toDouble() / rate) / rt60).coerceAtMost(0.98).toFloat()
            Comb(d, g)
        }
        val aps = listOf(
            Allpass((5.0 / 1000.0 * rate).roundToInt().coerceAtLeast(1), 0.5f),
            Allpass((1.7 / 1000.0 * rate).roundToInt().coerceAtLeast(1), 0.5f),
        )
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val dry = samples[i].toFloat()
            var wetSum = 0f
            for (c in combs) wetSum += c.process(dry)
            wetSum /= combs.size
            for (ap in aps) wetSum = ap.process(wetSum)
            val mixed = dry * (1f - w) + wetSum * w * 0.35f
            out[i] = mixed.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private class Comb(val size: Int, val feedback: Float) {
        private val buf = FloatArray(size)
        private var idx = 0
        fun process(x: Float): Float {
            val y = buf[idx]
            buf[idx] = x + y * feedback
            idx = if (idx + 1 == size) 0 else idx + 1
            return y
        }
    }

    private class Allpass(val size: Int, val g: Float) {
        private val buf = FloatArray(size)
        private var idx = 0
        fun process(x: Float): Float {
            val bufOut = buf[idx]
            buf[idx] = x + bufOut * g
            idx = if (idx + 1 == size) 0 else idx + 1
            return bufOut - x * g
        }
    }

    /**
     * Compressor: peak envelope follower with attack/release, dB-domain gain
     * law. ratio <= 1 is transparent; material below threshold is bit-exact.
     */
    fun compress(samples: ShortArray, rate: Int, c: Effect.Compressor): ShortArray {
        if (samples.isEmpty() || c.ratio <= 1.0) return samples
        val thresholdLin = 10.0.pow(c.thresholdDb / 20.0) * 32767.0
        val r = rate.coerceAtLeast(1)
        val attackCoef = if (c.attackMs <= 0.0) 0.0 else exp(-1.0 / (c.attackMs * 0.001 * r))
        val releaseCoef = if (c.releaseMs <= 0.0) 0.0 else exp(-1.0 / (c.releaseMs * 0.001 * r))
        val out = ShortArray(samples.size)
        var env = 0.0
        for (i in samples.indices) {
            val x = abs(samples[i].toDouble())
            val coef = if (x > env) attackCoef else releaseCoef
            env = coef * env + (1.0 - coef) * x
            if (env > thresholdLin && env > 0.0) {
                val target = thresholdLin + (env - thresholdLin) / c.ratio
                val gainLin = target / env
                out[i] = (samples[i] * gainLin).roundToInt().coerceIn(-32768, 32767).toShort()
            } else {
                out[i] = samples[i]
            }
        }
        return out
    }

    fun equalize(samples: ShortArray, rate: Int, eq: Effect.Equalizer): ShortArray {
        if (eq.frequenciesHz.isEmpty() || samples.isEmpty()) return samples
        var out = samples
        eq.frequenciesHz.forEachIndexed { i, f ->
            val g = eq.gainsDb.getOrElse(i) { 0.0 }
            if (g != 0.0) {
                out = biquadPeaking(out, rate, f, g, eq.qFactors.getOrElse(i) { 0.707 })
            }
        }
        return out
    }

    /** RBJ peaking EQ biquad. */
    fun biquadPeaking(samples: ShortArray, rate: Int, freqHz: Double, gainDb: Double, q: Double): ShortArray {
        if (samples.isEmpty() || gainDb == 0.0) return samples
        val w0 = 2.0 * PI * freqHz.coerceIn(20.0, rate * 0.45) / rate
        val A = 10.0.pow(gainDb / 40.0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val b0 = 1.0 + alpha * A
        val b1 = -2.0 * cos(w0)
        val b2 = 1.0 - alpha * A
        val a0 = 1.0 + alpha / A
        val a1 = -2.0 * cos(w0)
        val a2 = 1.0 - alpha / A
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val x0 = samples[i].toDouble()
            val y = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x0; y2 = y1; y1 = y
            out[i] = y.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /** Peak limiter: ceiling from dBFS against 16-bit full scale 32768. */
    fun limit(samples: ShortArray, ceilingDb: Double): ShortArray {
        val ceiling = 10.0.pow(ceilingDb / 20.0) * 32768.0
        if (ceiling >= 32768.0) return samples
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = samples[i].toDouble()
            val a = abs(v)
            val y = if (a > ceiling) (if (v < 0) -ceiling else ceiling) else v
            out[i] = y.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    fun gain(samples: ShortArray, gainDb: Double): ShortArray {
        if (samples.isEmpty() || gainDb == 0.0) return samples
        val lin = 10.0.pow(gainDb / 20.0)
        return ShortArray(samples.size) { i ->
            (samples[i] * lin).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    // ------------------------------------------------------------- mixing

    /** Downmix interleaved channels to mono by averaging. */
    fun downmixToMono(samples: ShortArray, channels: Int): ShortArray {
        if (channels <= 1 || samples.isEmpty()) return samples
        val frames = samples.size / channels
        val out = ShortArray(frames)
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) sum += samples[f * channels + c]
            out[f] = (sum / channels).toShort()
        }
        return out
    }

    /**
     * Stereo interleaved mix at [rate]. Per track: downmix, resample, chain,
     * gain, constant-power pan, mute/solo, then place at [MixTrack.offsetMs];
     * optional [master] runs on the full padded length. Edits (trim/fade/
     * normalize) are applied by [Renderer] before this call.
     *
     * [onProgress] is the accumulation fraction 0..1, invoked once per block
     * and again at 1 before [master]. [cancel] is polled between tracks and
     * between 64K-sample blocks; true throws [MixCancelledException]. Both
     * default to null so existing callers are unchanged.
     */
    fun mix(
        tracks: List<MixTrack>,
        rate: Int,
        master: EffectChain? = null,
        onProgress: ((Float) -> Unit)? = null,
        cancel: (() -> Boolean)? = null,
    ): ShortArray {
        if (cancel?.invoke() == true) throw MixCancelledException()
        if (tracks.isEmpty()) return ShortArray(0)
        val anySolo = tracks.any { it.solo && !it.muted }
        val prepared = ArrayList<PreparedTrack>()
        var maxLen = 0
        for (t in tracks) {
            if (cancel?.invoke() == true) throw MixCancelledException()
            if (t.muted || (anySolo && !t.solo)) continue
            if (t.samples.isEmpty()) continue
            var mono = if (t.channels > 1) downmixToMono(t.samples, t.channels) else t.samples
            if (t.sampleRate > 0 && t.sampleRate != rate) mono = resample(mono, t.sampleRate, rate)
            mono = applyChain(mono, rate, t.chain)
            val gainLin = 10.0.pow(t.gainDb / 20.0).toFloat()
            val angle = (t.pan.coerceIn(-1.0, 1.0) + 1.0) * PI / 4.0
            val gl = (gainLin * cos(angle)).toFloat()
            val gr = (gainLin * sin(angle)).toFloat()
            val padFrames = if (t.offsetMs <= 0L || rate <= 0) 0
            else (t.offsetMs.toDouble() * rate / 1000.0).roundToInt().coerceAtLeast(0)
            prepared.add(PreparedTrack(mono, gl, gr, padFrames))
            val end = padFrames + mono.size
            if (end > maxLen) maxLen = end
        }
        if (maxLen == 0) {
            onProgress?.invoke(1f)
            return ShortArray(0)
        }
        val acc = FloatArray(maxLen * 2)
        val block = 64 * 1024
        var done = 0L
        val total = prepared.sumOf { it.samples.size.toLong() }.coerceAtLeast(1L)
        for (p in prepared) {
            if (cancel?.invoke() == true) throw MixCancelledException()
            var i = 0
            val samples = p.samples
            while (i < samples.size) {
                val n = minOf(block, samples.size - i)
                val end = i + n
                while (i < end) {
                    val dst = i + p.offsetFrames
                    val v = samples[i].toFloat()
                    acc[dst * 2] += v * p.gl
                    acc[dst * 2 + 1] += v * p.gr
                    i++
                }
                done += n
                onProgress?.invoke((done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                if (cancel?.invoke() == true) throw MixCancelledException()
            }
        }
        onProgress?.invoke(1f)
        if (cancel?.invoke() == true) throw MixCancelledException()
        if (master != null && !master.isEmpty) {
            val left = ShortArray(maxLen) { i -> clampShort(acc[i * 2]) }
            val right = ShortArray(maxLen) { i -> clampShort(acc[i * 2 + 1]) }
            val l2 = applyChain(left, rate, master)
            val r2 = applyChain(right, rate, master)
            if (cancel?.invoke() == true) throw MixCancelledException()
            return ShortArray(maxLen * 2) { idx -> if (idx % 2 == 0) l2[idx / 2] else r2[idx / 2] }
        }
        return ShortArray(maxLen * 2) { idx -> clampShort(acc[idx]) }
    }

    private class PreparedTrack(
        val samples: ShortArray,
        val gl: Float,
        val gr: Float,
        val offsetFrames: Int,
    )

    private fun clampShort(v: Float): Short =
        v.roundToInt().coerceIn(-32768, 32767).toShort()

    // ------------------------------------------------------------- peaks

    /** Down-normalized peak envelope 0..1 with [buckets] buckets. */
    fun peaks(samples: ShortArray, channels: Int, buckets: Int): FloatArray {
        val out = FloatArray(buckets.coerceAtLeast(0))
        if (out.isEmpty()) return out
        val ch = channels.coerceAtLeast(1)
        val frames = samples.size / ch
        if (frames <= 0) return out
        for (b in out.indices) {
            val start = (b.toLong() * frames / out.size).toInt()
            val end = (((b + 1).toLong() * frames) / out.size).toInt()
                .coerceAtLeast(start + 1).coerceAtMost(frames)
            var maxAbs = 0
            for (f in start until end) {
                var sum = 0
                for (c in 0 until ch) sum += samples[f * ch + c]
                val v = abs(sum / ch)
                if (v > maxAbs) maxAbs = v
            }
            out[b] = (maxAbs / 32768f).coerceIn(0f, 1f)
        }
        return out
    }

    // ------------------------------------------------------------- WAV I/O

    fun writeWav(file: File, samples: ShortArray, sampleRate: Int, channels: Int) {
        val ch = channels.coerceAtLeast(1)
        file.parentFile?.mkdirs()
        val dataBytes = samples.size.toLong() * 2L
        FileOutputStream(file).use { os ->
            os.write("RIFF".toByteArray(Charsets.US_ASCII))
            os.write(intLE(36 + dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
            os.write("WAVE".toByteArray(Charsets.US_ASCII))
            os.write("fmt ".toByteArray(Charsets.US_ASCII))
            os.write(intLE(16))
            os.write(shortLE(1))
            os.write(shortLE(ch))
            os.write(intLE(sampleRate))
            os.write(intLE(sampleRate * ch * 2))
            os.write(shortLE(ch * 2))
            os.write(shortLE(16))
            os.write("data".toByteArray(Charsets.US_ASCII))
            os.write(intLE(dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
            val chunkSamples = 64 * 1024
            var i = 0
            while (i < samples.size) {
                val n = minOf(chunkSamples, samples.size - i)
                val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (j in 0 until n) bb.putShort(samples[i + j])
                os.write(bb.array())
                i += n
            }
        }
    }

    /** Reads a 16-bit PCM WAV (mono/stereo, any bit-identical chunk layout). */
    fun readWav(file: File): WavData {
        val bytes = FileInputStream(file).use { it.readBytes() }
        require(bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()
        ) { "Not a WAV file: ${file.name}" }
        var rate = 44100
        var channels = 1
        var dataStart = -1
        var dataLen = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = leInt(bytes, pos + 4)
            if (size < 0) break
            when (chunkId) {
                "fmt " -> if (pos + 8 + 16 <= bytes.size) {
                    channels = (bytes[pos + 10].toInt() and 0xff).or((bytes[pos + 11].toInt() and 0xff) shl 8).coerceAtLeast(1)
                    rate = leInt(bytes, pos + 12)
                }
                "data" -> { dataStart = pos + 8; dataLen = size }
            }
            pos += 8 + size + (size and 1)
        }
        require(dataStart >= 0) { "WAV has no data chunk: ${file.name}" }
        val end = minOf(dataStart.toLong() + dataLen.toLong(), bytes.size.toLong()).toInt()
        val sampleCount = ((end - dataStart).coerceAtLeast(0)) / 2
        val samples = ShortArray(sampleCount)
        for (i in 0 until sampleCount) {
            val j = dataStart + i * 2
            samples[i] = ((bytes[j].toInt() and 0xff) or ((bytes[j + 1].toInt() and 0xff) shl 8)).toShort()
        }
        return WavData(samples, rate, channels)
    }

    fun wavSampleRate(file: File): Int {
        val (payload, size) = findChunk(file, "fmt ")
        require(size >= 16) { "Invalid fmt chunk: ${file.name}" }
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(payload + 4)
            val b = ByteArray(4)
            raf.readFully(b)
            return leInt(b, 0)
        }
    }

    fun wavChannels(file: File): Int {
        val (payload, size) = findChunk(file, "fmt ")
        require(size >= 4) { "Invalid fmt chunk: ${file.name}" }
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(payload + 2)
            val b = ByteArray(2)
            raf.readFully(b)
            return ((b[0].toInt() and 0xff) or ((b[1].toInt() and 0xff) shl 8)).coerceAtLeast(1)
        }
    }

    fun wavDataOffset(file: File): Long = findChunk(file, "data").first

    fun wavDataLength(file: File): Int = findChunk(file, "data").second

    private fun findChunk(file: File, id: String): Pair<Long, Int> {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 12) throw IllegalArgumentException("Not a WAV file: ${file.name}")
            var pos = 12L
            val header = ByteArray(8)
            while (pos + 8 <= raf.length()) {
                raf.seek(pos)
                raf.readFully(header)
                val chunkId = String(header, 0, 4, Charsets.US_ASCII)
                val size = leInt(header, 4)
                if (chunkId == id) return pos + 8 to size
                if (size < 0) break
                pos += 8L + size + (size and 1)
            }
        }
        throw IllegalArgumentException("WAV has no '$id' chunk: ${file.name}")
    }

    private fun leInt(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xff) or
            ((b[off + 1].toInt() and 0xff) shl 8) or
            ((b[off + 2].toInt() and 0xff) shl 16) or
            ((b[off + 3].toInt() and 0xff) shl 24)

    private fun intLE(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(), (v shr 8 and 0xff).toByte(),
        (v shr 16 and 0xff).toByte(), (v shr 24 and 0xff).toByte(),
    )

    private fun shortLE(v: Int): ByteArray =
        byteArrayOf((v and 0xff).toByte(), (v shr 8 and 0xff).toByte())
}
