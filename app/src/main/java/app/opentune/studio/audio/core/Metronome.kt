package app.opentune.studio.audio.core

import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.round
import kotlin.math.sin

/**
 * Pure click-track generator. No Android imports.
 *
 * Beat timing uses [beatIntervalMs] so a count-in wait of
 * `clickCount * beatIntervalMs` lines up with click onsets.
 * Each click is a ~10 ms exponentially decaying sine. Beat 0 of every bar
 * is an accent (1500 Hz, full scale × [accentGain]); other beats are
 * 1000 Hz at half scale. [bars] == 0 yields an empty buffer.
 */
object Metronome {
    const val CLICK_MS = 10.0
    const val ACCENT_HZ = 1500.0
    const val BEAT_HZ = 1000.0

    fun beatIntervalMs(bpm: Int): Long {
        val clamped = bpm.coerceIn(20, 300)
        return round(60_000.0 / clamped).toLong()
    }

    fun clickCount(bpm: Int, beatsPerBar: Int, bars: Int): Int {
        if (bars <= 0) return 0
        return beatsPerBar.coerceIn(1, 16) * bars
    }

    /** Samples from one beat onset to the next at [rate]. */
    fun hopSamples(bpm: Int, rate: Int): Int {
        val safeRate = rate.coerceAtLeast(1)
        return round(beatIntervalMs(bpm) * safeRate / 1000.0).toInt().coerceAtLeast(1)
    }

    fun clickLengthSamples(rate: Int): Int =
        round(rate.coerceAtLeast(1) * CLICK_MS / 1000.0).toInt().coerceAtLeast(1)

    /**
     * Mono PCM click track. Length is every beat onset plus one click tail
     * so the last ping is not truncated. Deterministic.
     */
    fun clicks(
        bpm: Int,
        beatsPerBar: Int,
        bars: Int,
        rate: Int,
        accentGain: Float = 1.0f,
    ): ShortArray {
        val beats = clickCount(bpm, beatsPerBar, bars)
        if (beats == 0) return ShortArray(0)
        val safeRate = rate.coerceAtLeast(1)
        val perBar = beatsPerBar.coerceIn(1, 16)
        val hop = hopSamples(bpm, safeRate)
        val clickLen = clickLengthSamples(safeRate)
        val out = ShortArray((beats - 1) * hop + clickLen)
        val gain = accentGain.coerceIn(0f, 4f)
        for (beat in 0 until beats) {
            val accent = beat % perBar == 0
            writeClick(out, beat * hop, safeRate, clickLen, accent, gain)
        }
        return out
    }

    fun clickTrackWav(file: File, bpm: Int, beatsPerBar: Int, bars: Int, rate: Int) {
        Dsp.writeWav(file, clicks(bpm, beatsPerBar, bars, rate), rate.coerceAtLeast(1), 1)
    }

    private fun writeClick(
        out: ShortArray,
        start: Int,
        rate: Int,
        clickLen: Int,
        accent: Boolean,
        accentGain: Float,
    ) {
        val freq = if (accent) ACCENT_HZ else BEAT_HZ
        val amp = if (accent) 32767.0 * accentGain else 16383.5
        // ~3 ms time constant → audible decay across the 10 ms ping.
        val tau = rate * 0.003
        for (i in 0 until clickLen) {
            val idx = start + i
            if (idx >= out.size) return
            val env = exp(-i / tau)
            val v = amp * env * sin(2.0 * PI * freq * i / rate)
            out[idx] = v.toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
