package app.opentune.studio.audio.core

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * Peak envelope read from a WAV data chunk in frame-aligned blocks.
 * Does not load the file. Bucket math matches [Dsp.peaks] exactly:
 * `start = b * frames / buckets`, `end = max(start + 1, (b + 1) * frames / buckets)` clamped.
 */
internal object Peaks {
    private const val BLOCK_FRAMES = 64 * 1024

    fun compute(file: File, buckets: Int): FloatArray {
        val n = buckets.coerceAtLeast(0)
        val out = FloatArray(n)
        if (n == 0) return out
        val channels = Dsp.wavChannels(file).coerceAtLeast(1)
        val dataOff = Dsp.wavDataOffset(file)
        val declared = Dsp.wavDataLength(file)
        require(declared >= 0) { "WAV has no data chunk: ${file.name}" }
        RandomAccessFile(file, "r").use { raf ->
            val available = (raf.length() - dataOff).coerceAtLeast(0L)
            val pcmBytes = minOf(declared.toLong(), available)
            val sampleCount = (pcmBytes / 2L).toInt()
            val frames = sampleCount / channels
            if (frames <= 0) return out
            // Overlap only when frames < buckets; the PCM is then smaller than the output.
            if (frames < n) {
                return Dsp.peaks(readSamples(raf, dataOff, sampleCount), channels, n)
            }
            val bytesPerFrame = channels * 2
            val blockFrames = minOf(BLOCK_FRAMES, (1024 * 1024 / bytesPerFrame).coerceAtLeast(1))
            val buf = ByteArray(blockFrames * bytesPerFrame)
            var b = 0
            var peak = 0
            var bucketStart = 0
            var bucketEnd = bucketEnd(0, frames, n)
            var frame = 0
            while (frame < frames && b < n) {
                val nRead = minOf(blockFrames, frames - frame)
                raf.seek(dataOff + frame.toLong() * bytesPerFrame)
                raf.readFully(buf, 0, nRead * bytesPerFrame)
                var i = 0
                while (i < nRead && b < n) {
                    val f = frame + i
                    while (b < n && f >= bucketEnd) {
                        out[b] = (peak / 32768f).coerceIn(0f, 1f)
                        b++
                        peak = 0
                        if (b >= n) break
                        bucketStart = (b.toLong() * frames / n).toInt()
                        bucketEnd = bucketEnd(b, frames, n)
                    }
                    if (b >= n) break
                    if (f < bucketStart) {
                        i += bucketStart - f
                        continue
                    }
                    var sum = 0
                    val base = i * bytesPerFrame
                    for (c in 0 until channels) {
                        val j = base + c * 2
                        val lo = buf[j].toInt() and 0xff
                        val hi = buf[j + 1].toInt() and 0xff
                        sum += (lo or (hi shl 8)).toShort().toInt()
                    }
                    val v = abs(sum / channels)
                    if (v > peak) peak = v
                    i++
                }
                frame += nRead
            }
            if (b < n) out[b] = (peak / 32768f).coerceIn(0f, 1f)
        }
        return out
    }

    private fun bucketEnd(b: Int, frames: Int, buckets: Int): Int {
        val start = (b.toLong() * frames / buckets).toInt()
        return (((b + 1).toLong() * frames) / buckets).toInt()
            .coerceAtLeast(start + 1)
            .coerceAtMost(frames)
    }

    private fun readSamples(raf: RandomAccessFile, offset: Long, sampleCount: Int): ShortArray {
        raf.seek(offset)
        val bytes = ByteArray(sampleCount * 2)
        raf.readFully(bytes)
        return ShortArray(sampleCount) { i ->
            val j = i * 2
            ((bytes[j].toInt() and 0xff) or ((bytes[j + 1].toInt() and 0xff) shl 8)).toShort()
        }
    }
}
