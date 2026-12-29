package app.opentune.studio.audio.core

import java.io.File

/**
 * File-level render pipeline on top of [Dsp]: track rendering with a chain,
 * full stereo mixdown with master bus, waveform peaks and duration.
 */
object Renderer {
    const val RATE = 44100

    /** Render a single take with its chain to [output] (mono 44.1 kHz WAV). */
    fun renderTrack(input: File, output: File, chain: EffectChain) {
        val wav = Dsp.readWav(input)
        var mono = if (wav.channels > 1) Dsp.downmixToMono(wav.samples, wav.channels) else wav.samples
        if (wav.sampleRate > 0 && wav.sampleRate != RATE) mono = Dsp.resample(mono, wav.sampleRate, RATE)
        val processed = Dsp.applyChain(mono, RATE, chain)
        Dsp.writeWav(output, processed, RATE, 1)
    }

    /**
     * Render all [inputs] (chain + gain/pan + mute/solo) through [master]
     * to stereo 44.1 kHz WAV at [output]. Missing/unreadable files are
     * skipped; throws if nothing readable remains.
     */
    fun renderMix(inputs: List<MixInput>, master: EffectChain?, output: File) {
        val tracks = inputs.mapNotNull { inp ->
            if (!inp.file.isFile) return@mapNotNull null
            val wav = runCatching { Dsp.readWav(inp.file) }.getOrNull() ?: return@mapNotNull null
            MixTrack(
                samples = wav.samples,
                sampleRate = wav.sampleRate,
                channels = wav.channels,
                gainDb = inp.gainDb,
                pan = inp.pan,
                muted = inp.muted,
                solo = inp.solo,
                chain = inp.chain,
            )
        }
        require(tracks.isNotEmpty()) { "No tracks to mix" }
        val mixed = Dsp.mix(tracks, RATE, master)
        Dsp.writeWav(output, mixed, RATE, 2)
    }

    /** Peak envelope (0..1) for waveform display. */
    fun peaks(file: File, buckets: Int = 160): FloatArray {
        val wav = Dsp.readWav(file)
        return Dsp.peaks(wav.samples, wav.channels, buckets)
    }

    /** Duration in milliseconds from WAV headers (no PCM read). */
    fun durationMs(file: File): Long {
        return try {
            val rate = Dsp.wavSampleRate(file)
            val channels = Dsp.wavChannels(file).coerceAtLeast(1)
            val dataLen = Dsp.wavDataLength(file)
            val frames = dataLen / (2 * channels)
            if (rate <= 0) 0L else frames.toLong() * 1000L / rate
        } catch (_: Exception) {
            0L
        }
    }
}
