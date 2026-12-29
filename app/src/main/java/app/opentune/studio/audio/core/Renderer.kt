package app.opentune.studio.audio.core

import java.io.File

/**
 * File-level render pipeline on top of [Dsp]: track rendering with a chain,
 * full stereo mixdown with master bus, waveform peaks and duration.
 *
 * Mixdown still accumulates in RAM (v1.1 option b — chunked effect processors
 * are not used). [estimatedMixBytes] is the pre-flight estimate; the UI warns
 * when that exceeds half the runtime heap and does not refuse the render.
 * Peaks stream from the data chunk and do not call [Dsp.readWav].
 */
object Renderer {
    const val RATE = 44100

    class CancelledException(message: String = "Render cancelled") : RuntimeException(message)

    /**
     * Render a single take to [output] (mono 44.1 kHz WAV).
     * Edits run after downmix/resample and before the effect chain:
     * trim → fade → normalize.
     *
     * Optional [onProgress] is coarse (0, 0.5, 0.9, 1). [cancel] is polled
     * around read, edits, and write. The file is published via `<output>.part`.
     */
    fun renderTrack(
        input: File,
        output: File,
        chain: EffectChain,
        trimStartMs: Long = 0,
        trimEndMs: Long = 0,
        fadeInMs: Int = 0,
        fadeOutMs: Int = 0,
        normalize: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
        cancel: (() -> Boolean)? = null,
    ) {
        val part = partFile(output)
        try {
            checkCancel(cancel)
            onProgress?.invoke(0f)
            val wav = Dsp.readWav(input)
            checkCancel(cancel)
            var mono = if (wav.channels > 1) Dsp.downmixToMono(wav.samples, wav.channels) else wav.samples
            if (wav.sampleRate > 0 && wav.sampleRate != RATE) mono = Dsp.resample(mono, wav.sampleRate, RATE)
            mono = EditOps.applyTrackEdits(
                mono, 1, RATE, trimStartMs, trimEndMs, fadeInMs, fadeOutMs, normalize,
            )
            onProgress?.invoke(0.5f)
            checkCancel(cancel)
            val processed = Dsp.applyChain(mono, RATE, chain)
            checkCancel(cancel)
            onProgress?.invoke(0.9f)
            output.parentFile?.mkdirs()
            Dsp.writeWav(part, processed, RATE, 1)
            checkCancel(cancel)
            publish(part, output)
            onProgress?.invoke(1f)
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    /**
     * Render all [inputs] (chain + gain/pan + mute/solo) through [master]
     * to stereo 44.1 kHz WAV at [output]. Missing/unreadable files are
     * skipped; throws if nothing readable remains.
     *
     * [onProgress] is monotonic in 0..1: track load+edit 0..0.35, mix
     * accumulation 0.35..0.85, master 0.85..0.95, WAV write 0.95..1.
     * [cancel] is polled between tracks, between mix blocks, and before/after
     * master and write. Output is written to `<output>.part` and renamed into
     * place only on success; cancel or failure deletes the temp and does not
     * create [output].
     */
    fun renderMix(
        inputs: List<MixInput>,
        master: EffectChain?,
        output: File,
        onProgress: ((Float) -> Unit)? = null,
        cancel: (() -> Boolean)? = null,
    ) {
        val part = partFile(output)
        var last = -1f
        fun progress(p: Float) {
            val v = p.coerceIn(0f, 1f)
            if (v < last) return
            last = v
            onProgress?.invoke(v)
        }
        try {
            checkCancel(cancel)
            progress(0f)
            val total = inputs.size.coerceAtLeast(1)
            val tracks = ArrayList<MixTrack>(inputs.size)
            inputs.forEachIndexed { i, inp ->
                checkCancel(cancel)
                progress(0.35f * i / total.toFloat())
                if (!inp.file.isFile) {
                    progress(0.35f * (i + 1) / total.toFloat())
                    return@forEachIndexed
                }
                val wav = runCatching { Dsp.readWav(inp.file) }.getOrNull()
                if (wav == null) {
                    progress(0.35f * (i + 1) / total.toFloat())
                    return@forEachIndexed
                }
                checkCancel(cancel)
                val edited = EditOps.applyTrackEdits(
                    wav.samples,
                    wav.channels,
                    wav.sampleRate,
                    inp.trimStartMs,
                    inp.trimEndMs,
                    inp.fadeInMs,
                    inp.fadeOutMs,
                    inp.normalize,
                )
                tracks.add(
                    MixTrack(
                        samples = edited,
                        sampleRate = wav.sampleRate,
                        channels = wav.channels,
                        gainDb = inp.gainDb,
                        pan = inp.pan,
                        muted = inp.muted,
                        solo = inp.solo,
                        chain = inp.chain,
                        offsetMs = inp.offsetMs,
                    ),
                )
                progress(0.35f * (i + 1) / total.toFloat())
            }
            require(tracks.isNotEmpty()) { "No tracks to mix" }
            checkCancel(cancel)
            progress(0.35f)
            try {
                Dsp.mix(
                    tracks,
                    RATE,
                    master,
                    onProgress = { frac -> progress(0.35f + 0.50f * frac.coerceIn(0f, 1f)) },
                    cancel = cancel,
                )
            } catch (e: Dsp.MixCancelledException) {
                throw CancelledException()
            }.also { mixed ->
                checkCancel(cancel)
                progress(0.95f)
                output.parentFile?.mkdirs()
                Dsp.writeWav(part, mixed, RATE, 2)
                checkCancel(cancel)
                publish(part, output)
                progress(1f)
            }
        } catch (t: Throwable) {
            part.delete()
            if (t is Dsp.MixCancelledException) throw CancelledException()
            throw t
        }
    }

    /**
     * Rough RAM for an in-memory mix. Does not throw.
     *
     * Formula: sum over readable inputs of PCM data-chunk bytes × 3
     * (decoded [ShortArray], edited/prepared copy, and float accumulators).
     * Missing or unreadable files contribute 0.
     */
    fun estimatedMixBytes(inputs: List<MixInput>): Long {
        var sum = 0L
        for (inp in inputs) {
            if (!inp.file.isFile) continue
            val data = runCatching { Dsp.wavDataLength(inp.file).toLong().coerceAtLeast(0L) }.getOrDefault(0L)
            sum += data * 3L
        }
        return sum
    }

    /** Peak envelope (0..1) for waveform display. Streams the data chunk. */
    fun peaks(file: File, buckets: Int = 160): FloatArray = Peaks.compute(file, buckets)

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

    private fun checkCancel(cancel: (() -> Boolean)?) {
        if (cancel?.invoke() == true) throw CancelledException()
    }

    private fun partFile(output: File): File = File(output.path + ".part")

    /** Rename [part] onto [output]. On failure, copy then delete the temp. */
    private fun publish(part: File, output: File) {
        if (part.renameTo(output)) return
        try {
            part.copyTo(output, overwrite = true)
        } catch (t: Throwable) {
            output.delete()
            throw t
        } finally {
            part.delete()
        }
    }
}
