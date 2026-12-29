package app.opentune.studio.audio.android

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.opentune.studio.audio.core.Dsp
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Brings external audio (files picked from the system picker, share-sheet
 * URIs) into the app's canonical form: mono 16-bit PCM WAV at 44100 Hz.
 *
 * WAV input is normalized in place; anything else is decoded with
 * MediaCodec/MediaExtractor. Every path cleans up its temp files, and
 * failures throw IOException with the cause attached.
 */
object AudioImporter {

    private const val TARGET_RATE = 44100

    fun importToWav(context: Context, uri: Uri, outDir: File): File {
        val ts = System.currentTimeMillis()
        val temp = File(context.cacheDir, "import-$ts.tmp")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            } ?: throw IOException("Import failed: cannot open $uri")

            if (isWav(temp)) {
                val wav = Dsp.readWav(temp)
                val mono = downmix(wav.samples, wav.channels)
                val pcm = if (wav.sampleRate != TARGET_RATE) {
                    Dsp.resample(mono, wav.sampleRate, TARGET_RATE)
                } else {
                    mono
                }
                return finish(temp, outDir, ts, pcm)
            }

        val decoded = decodeToMono(temp)
        val pcm = if (decoded.sampleRate != TARGET_RATE) {
            Dsp.resample(decoded.samples, decoded.sampleRate, TARGET_RATE)
        } else {
            decoded.samples
        }
            return finish(temp, outDir, ts, pcm)
        } catch (e: Exception) {
            temp.delete()
            if (e is IOException) throw e
            throw IOException("Import failed: ${e.message}", e)
        }
    }

    private fun isWav(f: File): Boolean {
        if (f.length() < 12) return false
        val header = ByteArray(12)
        f.inputStream().use { input ->
            var off = 0
            while (off < header.size) {
                val r = input.read(header, off, header.size - off)
                if (r <= 0) return false
                off += r
            }
        }
        return header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()
    }

    private fun finish(temp: File, outDir: File, ts: Long, pcm: ShortArray): File {
        outDir.mkdirs()
        val out = File(outDir, "import-$ts.wav")
        Dsp.writeWav(out, pcm, TARGET_RATE, 1)
        temp.delete()
        return out
    }

    private fun downmix(samples: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return samples
        if (channels == 2) {
            return ShortArray(samples.size / 2) { i ->
                (((samples[2 * i].toInt() + samples[2 * i + 1].toInt()) / 2)).toShort()
            }
        }
        // >2 channels: average all channels of each frame.
        val frames = samples.size / channels
        return ShortArray(frames) { f ->
            var sum = 0L
            for (c in 0 until channels) sum += samples[f * channels + c].toInt()
            (sum / channels).toShort()
        }
    }

    /**
     * Decode [f] with MediaCodec and return its audio as mono 16-bit PCM
     * plus its sample rate. Float output is clamped to 16-bit range;
     * stereo (or more) is averaged down to mono. The whole decode lives in
     * one growable ShortArray — a 5-minute stereo take is ~26 MB after
     * downmix, which is fine.
     */
    private fun decodeToMono(f: File): DecodedAudio {
        val extractor = MediaExtractor()
        extractor.setDataSource(f.absolutePath)
        var trackIndex = -1
        var mime: String? = null
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val m = format.getString(MediaFormat.KEY_MIME)
            if (m != null && m.startsWith("audio/") && trackIndex < 0) {
                trackIndex = i
                mime = m
            }
        }
        if (trackIndex < 0 || mime == null) {
            extractor.release()
            throw IOException("Import failed: no audio track in ${f.name}")
        }
        extractor.selectTrack(trackIndex)

        val codec = android.media.MediaCodec.createDecoderByType(mime)
        val acc = ShortAccumulator()
        try {
            codec.configure(extractor.getTrackFormat(trackIndex), null, null, 0)
            codec.start()

            var sampleRate = 44100
            var channelCount = 1
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var formatKnown = false
            var inputDone = false
            var eos = false
            val info = MediaCodec.BufferInfo()
            while (!eos) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex) ?: continue
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).let { if (it > 0) sampleRate = it }
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).let { if (it > 0) channelCount = it }
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING).let { if (it != 0) pcmEncoding = it }
                        }
                        formatKnown = true
                    }
                    outIndex >= 0 -> {
                        val buf = codec.getOutputBuffer(outIndex) ?: continue
                        if (info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            buf.get(chunk)
                            acc.append(chunk, pcmEncoding, channelCount)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos = true
                    }
                }
            }
            if (!formatKnown) throw IOException("Import failed: decoder reported no output format")
            if (acc.size == 0) throw IOException("Import failed: No audio decoded")
            return DecodedAudio(acc.toMono(), sampleRate)
        } finally {
            try {
                codec.stop()
            } catch (_: IllegalStateException) {
            } catch (_: IllegalArgumentException) {
            }
            codec.release()
            extractor.release()
        }
    }

    private class DecodedAudio(val samples: ShortArray, val sampleRate: Int)

    /** Growable little-endian 16-bit PCM buffer that downmixes on append. */
    private class ShortAccumulator {
        private var data = ShortArray(1024)
        private var count = 0

        val size: Int get() = count

        fun append(bytes: ByteArray, pcmEncoding: Int, channels: Int) {
            val ch = channels.coerceAtLeast(1)
            val frames = bytes.size / (2 * ch)
            if (frames == 0) return
            ensure(count + frames)
            when (pcmEncoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    for (f in 0 until frames) {
                        var sum = 0f
                        for (c in 0 until ch) sum += bb.get(f * ch + c)
                        val clamped = when {
                            sum / ch > 1f -> 32767f
                            sum / ch < -1f -> -32768f
                            else -> sum / ch * 32767f
                        }
                        data[count + f] = clamped.toInt().toShort()
                    }
                }
                else -> {
                    // 16-bit (default), 8-bit, or anything exotic: treat as LE 16-bit.
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    for (f in 0 until frames) {
                        var sum = 0
                        for (c in 0 until ch) sum += bb.get(f * ch + c).toInt()
                        data[count + f] = (sum / ch).toShort()
                    }
                }
            }
            count += frames
        }

        fun toMono(): ShortArray = data.copyOf(count)

        private fun ensure(needed: Int) {
            if (needed <= data.size) return
            var newSize = data.size
            while (newSize < needed) newSize = newSize * 2
            val nd = ShortArray(newSize)
            data.copyInto(nd)
            data = nd
        }
    }
}