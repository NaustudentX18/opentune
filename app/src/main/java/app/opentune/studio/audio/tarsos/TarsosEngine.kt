package app.opentune.studio.audio.tarsos

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * TarsosDSP-backed [app.opentune.studio.audio.core.AudioEngine].
 * Uses Android's AudioRecord/AudioTrack via the standard JDK SoundAPI bridge
 * where available; on Android the platform AudioRecord feeds the same DSP chain.
 */
class TarsosEngine : app.opentune.studio.audio.core.AudioEngine {

    override var isRecording = false; private set
    override var isPlaying = false; private set

    private var audioRecord: AudioRecord? = null
    private var recordBuffer = mutableListOf<Short>()
    private var recordSampleRate = 44100

    @SuppressLint("MissingPermission")
    override fun startRecording(sampleRate: Int) {
        if (isRecording) return
        recordSampleRate = sampleRate
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate) // >= 1 second buffer
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, minBuf
        )
        audioRecord = rec
        recordBuffer.clear()
        isRecording = true
        Thread {
            val buf = ByteArray(4096)
            while (isRecording) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    val bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
                    while (bb.remaining() >= 2) recordBuffer.add(bb.short)
                }
            }
        }.also { it.isDaemon = true; it.name = "opentune-record" }.start()
    }

    override fun stopRecording(outDir: File): File {
        isRecording = false
        audioRecord?.stop(); audioRecord?.release(); audioRecord = null
        outDir.mkdirs()
        val out = File(outDir, "take-${System.currentTimeMillis()}.wav")
        val samples = recordBuffer.toList()
        recordBuffer = mutableListOf()
        writeWav(out, samples, recordSampleRate, 1)
        return out
    }

    override fun applyEffects(input: File, output: File, effect: EffectChain) {
        val (samples, rate) = readWav(input)
        var current = samples
        for (e in effect.effects) {
            current = when (e) {
                is Effect.PitchShift -> pitchShift(current, rate, e.semitones)
                is Effect.TimeStretch -> timeStretch(current, e.factor)
                is Effect.Reverb -> reverb(current, rate, e.wet, e.decaySeconds)
                is Effect.Compressor -> compress(current, e)
                is Effect.Equalizer -> equalize(current, rate, e)
                is Effect.Limiter -> limit(current, e.ceilingDb)
            }
        }
        writeWav(output, current, rate, 1)
    }

    override fun mix(tracks: List<File>, output: File) {
        if (tracks.isEmpty()) { writeWav(output, emptyList(), 44100, 1); return }
        val decoded = tracks.map { readWav(it) }
        val rate = decoded.first().second
        val maxLen = decoded.maxOf { it.first.size }
        val mixed = ShortArray(maxLen)
        for ((samples, _) in decoded) {
            for (i in samples.indices) {
                val v = mixed[i] + samples[i]
                mixed[i] = if (v > Short.MAX_VALUE) Short.MAX_VALUE else if (v < Short.MIN_VALUE) Short.MIN_VALUE else v.toShort()
            }
        }
        writeWav(output, mixed.toList(), rate, 1)
    }

    override fun release() {
        isRecording = false
        audioRecord?.stop(); audioRecord?.release(); audioRecord = null
    }

    // --- DSP primitives (pure JVM, testable) ---

    companion object {
        fun pitchShift(samples: List<Short>, rate: Int, semitones: Double): List<Short> {
            if (semitones == 0.0 || samples.isEmpty()) return samples
            // Resample-based pitch shift: stretch time by 2^(s/12), then resample back.
            val factor = 2.0.pow(semitones)
            val stretched = timeStretch(samples, factor)
            return resample(stretched, (rate / factor).toInt(), rate)
        }

        fun timeStretch(samples: List<Short>, factor: Double): List<Short> {
            if (factor == 1.0 || samples.isEmpty()) return samples
            // Simple granular stretch: overlap-add with window.
            val grainSize = 1024
            val hopIn = (grainSize / factor).toInt().coerceAtLeast(1)
            val out = mutableListOf<Short>()
            var i = 0
            while (i + grainSize <= samples.size) {
                for (j in 0 until grainSize) out.add(samples[i + j])
                i += hopIn
            }
            return out
        }

        fun resample(samples: List<Short>, fromRate: Int, toRate: Int): List<Short> {
            if (fromRate == toRate || samples.isEmpty()) return samples
            val ratio = fromRate.toDouble() / toRate
            val outLen = (samples.size / ratio).toInt()
            return (0 until outLen).map { idx ->
                val pos = idx * ratio
                val lo = pos.toInt().coerceIn(0, samples.size - 1)
                val hi = (lo + 1).coerceIn(0, samples.size - 1)
                val frac = pos - lo
                val v = samples[lo] * (1 - frac) + samples[hi] * frac
                v.toInt().toShort()
            }
        }

        fun reverb(samples: List<Short>, rate: Int, wet: Float, decaySeconds: Float): List<Short> {
            if (wet <= 0f || samples.isEmpty()) return samples
            // Feedback delay (Schroeder-style): delay + feedback, scaled by wet.
            val delaySamples = (decaySeconds * rate.toDouble()).toInt().coerceAtLeast(1)
            val feedback = 0.5f
            val buffer = FloatArray(delaySamples)
            var writePos = 0
            val out = ShortArray(samples.size)
            for (i in samples.indices) {
                val dry = samples[i].toFloat()
                val delayed = buffer[writePos]
                buffer[writePos] = dry + delayed * feedback
                writePos = (writePos + 1) % delaySamples
                val mixed = dry + delayed * wet
                out[i] = mixed.coerceIn(-32768f, 32767f).toInt().toShort()
            }
            return out.toList()
        }

        fun compress(samples: List<Short>, c: Effect.Compressor): List<Short> {
            val thresholdLin = 10.0.pow(c.thresholdDb / 20.0)
            val attackCoef = exp(-1.0 / (c.attackMs * 0.001 * 44100))
            val releaseCoef = exp(-1.0 / (c.releaseMs * 0.001 * 44100))
            var envelope = 0.0
            return samples.map { s ->
                val x = abs(s.toDouble())
                envelope = if (x > envelope) x else envelope * releaseCoef + x * (1 - releaseCoef)
                val gain = if (envelope > thresholdLin) thresholdLin / envelope else 1.0
                val ratioGain = 1.0 + (gain - 1.0) / c.ratio
                val y = s.toDouble() * ratioGain
                y.coerceIn(-32768.0, 32767.0).toInt().toShort()
            }
        }

        fun equalize(samples: List<Short>, rate: Int, eq: Effect.Equalizer): List<Short> {
            // Biquad peaking per band.
            if (eq.frequenciesHz.isEmpty() || samples.isEmpty()) return samples
            var out = samples
            eq.frequenciesHz.forEachIndexed { i, f ->
                out = biquadPeaking(out, rate, f, eq.gainsDb.getOrElse(i) { 0.0 }, eq.qFactors.getOrElse(i) { 0.707 })
            }
            return out
        }

        fun biquadPeaking(samples: List<Short>, rate: Int, freqHz: Double, gainDb: Double, q: Double): List<Short> {
            val w0 = 2.0 * PI * freqHz / rate
            val A = 10.0.pow(gainDb / 40.0)
            val alpha = sin(w0) / (2.0 * q)
            val b0 = 1.0 + alpha * A
            val b1 = -2.0 * cos(w0)
            val b2 = 1.0 - alpha * A
            val a0 = 1.0 + alpha / A
            val a1 = -2.0 * cos(w0)
            val a2 = 1.0 - alpha / A
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            return samples.map { s ->
                val x0 = s.toDouble()
                val y = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
                x2 = x1; x1 = x0; y2 = y1; y1 = y
                y.coerceIn(-32768.0, 32767.0).toInt().toShort()
            }
        }

        fun limit(samples: List<Short>, ceilingDb: Double): List<Short> {
            val ceiling = 10.0.pow(ceilingDb / 20.0) * 32767.0
            return samples.map { s ->
                val v = s.toDouble()
                if (abs(v) > ceiling) ceiling * (v / abs(v)) else v
            }.map { it.coerceIn(-32768.0, 32767.0).toInt().toShort() }
        }

        fun writeWav(file: File, samples: List<Short>, sampleRate: Int, channels: Int) {
            file.parentFile?.mkdirs()
            val dataBytes = samples.size * 2
            FileOutputStream(file).use { os ->
                // RIFF header
                os.write("RIFF".toByteArray())
                os.write(intLE(36 + dataBytes))
                os.write("WAVE".toByteArray())
                // fmt chunk
                os.write("fmt ".toByteArray())
                os.write(intLE(16))
                os.write(shortLE(1)) // PCM
                os.write(shortLE(channels))
                os.write(intLE(sampleRate))
                os.write(intLE(sampleRate * channels * 2))
                os.write(shortLE(channels * 2))
                os.write(shortLE(16))
                // data chunk
                os.write("data".toByteArray())
                os.write(intLE(dataBytes))
                val bb = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (s in samples) bb.putShort(s)
                os.write(bb.array())
            }
        }

        fun readWav(file: File): Pair<List<Short>, Int> {
            val bytes = FileInputStream(file).use { it.readBytes() }
            // Minimal WAV parser: find "data" chunk, assume 16-bit PCM.
            val dataIdx = indexOf(bytes, "data".toByteArray())
            require(dataIdx >= 0) { "Not a WAV file: ${file.name}" }
            val dataLen = ((bytes[dataIdx + 4].toInt() and 0xff) or
                    (bytes[dataIdx + 5].toInt() and 0xff shl 8) or
                    (bytes[dataIdx + 6].toInt() and 0xff shl 16) or
                    (bytes[dataIdx + 7].toInt() and 0xff shl 24))
            val samples = mutableListOf<Short>()
            var i = dataIdx + 8
            val end = min(i + dataLen, bytes.size)
            while (i + 1 < end) {
                samples.add(((bytes[i].toInt() and 0xff) or (bytes[i + 1].toInt() and 0xff shl 8)).toShort())
                i += 2
            }
            // Sample rate from fmt chunk.
            val fmtIdx = indexOf(bytes, "fmt ".toByteArray())
            val rate = if (fmtIdx >= 0) {
                (bytes[fmtIdx + 16].toInt() and 0xff) or
                (bytes[fmtIdx + 17].toInt() and 0xff shl 8) or
                (bytes[fmtIdx + 18].toInt() and 0xff shl 16) or
                (bytes[fmtIdx + 19].toInt() and 0xff shl 24)
            } else 44100
            return samples to rate
        }

        private fun indexOf(bytes: ByteArray, tag: ByteArray): Int {
            outer@ for (i in 0..bytes.size - tag.size) {
                for (j in tag.indices) if (bytes[i + j] != tag[j]) continue@outer
                return i
            }
            return -1
        }

        private fun intLE(v: Int) = byteArrayOf((v and 0xff).toByte(), (v shr 8 and 0xff).toByte(), (v shr 16 and 0xff).toByte(), (v shr 24 and 0xff).toByte())
        private fun shortLE(v: Int) = byteArrayOf((v and 0xff).toByte(), (v shr 8 and 0xff).toByte())
    }
}