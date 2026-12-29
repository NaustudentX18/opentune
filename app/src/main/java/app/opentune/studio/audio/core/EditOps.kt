package app.opentune.studio.audio.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Non-destructive edit primitives on interleaved 16-bit PCM.
 * Order for a track is always trim → fade → normalize.
 * Pure Kotlin (no Android imports).
 */
object EditOps {
    /** Peak target for [normalize]: about -1 dBFS, never full scale. */
    const val NORMALIZE_TARGET_DB = -1.0

    /**
     * Keep frames in `[startMs, endMs)`. [endMs] `<= 0` means the file end.
     * Times convert to frames by rounding; the result is exactly
     * `endFrame - startFrame` frames (no off-by-one). An inverted or empty
     * range returns an empty array.
     */
    fun trim(
        samples: ShortArray,
        channels: Int,
        startMs: Long,
        endMs: Long,
        rate: Int,
    ): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val totalFrames = samples.size / ch
        val start = msToFrames(startMs, rate, totalFrames)
        val end = if (endMs <= 0L) totalFrames else msToFrames(endMs, rate, totalFrames)
        if (start >= end) return ShortArray(0)
        return samples.copyOfRange(start * ch, end * ch)
    }

    /**
     * Linear per-frame fade-in (0→1) and fade-out (1→0). Overlapping ramps
     * multiply. A non-positive duration, or a ramp that rounds to zero frames,
     * is a no-op and returns [samples] unchanged.
     */
    fun fade(
        samples: ShortArray,
        channels: Int,
        rate: Int,
        fadeInMs: Int,
        fadeOutMs: Int,
    ): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val totalFrames = samples.size / ch
        if (totalFrames <= 0) return samples
        val fadeIn = if (fadeInMs <= 0) 0 else msToFrames(fadeInMs.toLong(), rate, totalFrames)
        val fadeOut = if (fadeOutMs <= 0) 0 else msToFrames(fadeOutMs.toLong(), rate, totalFrames)
        if (fadeIn == 0 && fadeOut == 0) return samples
        val out = ShortArray(samples.size)
        val usable = totalFrames * ch
        for (i in usable until samples.size) out[i] = samples[i]
        for (f in 0 until totalFrames) {
            var g = 1.0
            if (fadeIn > 0 && f < fadeIn) g *= f.toDouble() / fadeIn
            if (fadeOut > 0 && f >= totalFrames - fadeOut) {
                g *= (totalFrames - 1 - f).toDouble() / fadeOut
            }
            val base = f * ch
            for (c in 0 until ch) {
                out[base + c] = (samples[base + c] * g).roundToInt()
                    .coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    /**
     * Scale so the peak sits at [targetPeakDb] (relative to 32768). Silence is
     * returned unchanged. The result is clamped to the short range and is never
     * louder than the target.
     */
    fun normalize(
        samples: ShortArray,
        targetPeakDb: Double = NORMALIZE_TARGET_DB,
    ): ShortArray {
        var peak = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        if (peak == 0) return samples
        val target = 10.0.pow(targetPeakDb / 20.0) * 32768.0
        val scale = target / peak
        return ShortArray(samples.size) { i ->
            (samples[i] * scale).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /** Trim, then fade, then optional normalize. */
    fun applyTrackEdits(
        samples: ShortArray,
        channels: Int,
        rate: Int,
        trimStartMs: Long,
        trimEndMs: Long,
        fadeInMs: Int,
        fadeOutMs: Int,
        normalize: Boolean,
    ): ShortArray {
        val trimmed = trim(samples, channels, trimStartMs, trimEndMs, rate)
        val faded = fade(trimmed, channels, rate, fadeInMs, fadeOutMs)
        return if (normalize) normalize(faded) else faded
    }

    private fun msToFrames(ms: Long, rate: Int, totalFrames: Int): Int {
        if (ms <= 0L || rate <= 0 || totalFrames <= 0) return 0
        return (ms.toDouble() * rate / 1000.0).roundToInt().coerceIn(0, totalFrames)
    }
}
