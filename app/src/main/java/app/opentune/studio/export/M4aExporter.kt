package app.opentune.studio.export

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import app.opentune.studio.audio.core.AudioExporter
import app.opentune.studio.audio.core.ExportFormat
import app.opentune.studio.audio.tarsos.TarsosEngine
import java.io.File

/**
 * M4A/AAC export via Android MediaCodec: WAV PCM in, AAC-in-MP4 out.
 * Zero extra dependencies (platform encoder), honors the no-NDK stack.
 */
class M4aExporter : AudioExporter {
    override val format = ExportFormat.M4A

    override fun export(input: File, output: File) {
        exportStream(input, output)
    }

    companion object {
        /**
         * Encode a WAV file to M4A by streaming: the input is read in
         * chunks and fed to the encoder without ever holding the whole
         * PCM in memory. Avoids OOM on long takes (minutes+).
         */
        fun exportStream(input: File, output: File, chunkSamples: Int = 64 * 1024) {
            require(input.isFile) { "Input file does not exist: ${input.name}" }
            val rate = TarsosEngine.wavSampleRate(input)
            exportPcmStream(input, rate, 1, output, chunkSamples)
        }

        /**
         * Encode raw 16-bit LE PCM [samples] to an M4A file at [output].
         * Shared by the export UI and stem export (B1).
         */
        fun exportPcm(samples: List<Short>, sampleRate: Int, channels: Int, output: File) {
            output.parentFile?.mkdirs()
            val pcmBytes = ByteArray(samples.size * 2)
            for ((i, s) in samples.withIndex()) {
                pcmBytes[2 * i] = (s.toInt() and 0xff).toByte()
                pcmBytes[2 * i + 1] = (s.toInt() shr 8 and 0xff).toByte()
            }
            encodeWithSource(ByteArrayPcmSource(pcmBytes), sampleRate, channels, output)
        }

        /**
         * Encode [inputFile] to M4A by reading its data chunk in
         * [chunkSamples]-sample chunks. The whole PCM never lives in memory.
         */
        private fun exportPcmStream(inputFile: File, sampleRate: Int, channels: Int, output: File, chunkSamples: Int) {
            output.parentFile?.mkdirs()
            val dataOffset = TarsosEngine.wavDataOffset(inputFile)
            val dataLen = TarsosEngine.wavDataLength(inputFile)
            val totalBytes = dataLen.toLong() * 2
            val chunkBytes = chunkSamples.coerceAtLeast(1) * 2
            val source = object : PcmSource {
                var offset = 0L
                override fun next(maxBytes: Int): ByteArray? {
                    val remaining = totalBytes - offset
                    if (remaining <= 0) return null
                    val n = minOf(maxBytes, chunkBytes, remaining.toInt()).coerceAtLeast(1)
                    val b = ByteArray(n)
                    java.io.RandomAccessFile(inputFile, "r").use { raf ->
                        raf.seek(dataOffset + offset)
                        var read = 0
                        while (read < n) {
                            val r = raf.read(b, read, n - read)
                            if (r <= 0) break
                            read += r
                        }
                        if (read < n) return null // truncated file
                    }
                    offset += n
                    return b
                }
            }
            encodeWithSource(source, sampleRate, channels, output)
        }

        /** Core encoder loop: feed [src] chunk-by-chunk into AAC, mux to [output]. */
        private fun encodeWithSource(src: PcmSource, sampleRate: Int, channels: Int, output: File) {
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()

                val info = MediaCodec.BufferInfo()
                var offset = 0L
                var inputDone = false
                var eosSeen = false
                var trackIndex = -1
                while (!eosSeen) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buf = codec.getInputBuffer(inIndex)!!
                            buf.clear()
                            val chunk = src.next(buf.capacity())
                            if (chunk != null && chunk.isNotEmpty()) {
                                buf.put(chunk)
                                codec.queueInputBuffer(inIndex, 0, chunk.size, offset, 0)
                                offset += chunk.size
                            } else {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.getOutputFormat())
                            muxer.start()
                        }
                        outIndex >= 0 -> {
                            val buf = codec.getOutputBuffer(outIndex)!!
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            if (info.size > 0 && trackIndex >= 0) muxer.writeSampleData(trackIndex, buf, info)
                            codec.releaseOutputBuffer(outIndex, false)
                            eosSeen = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        }
                    }
                }
                codec.stop()
                muxer.stop()
            } finally {
                codec.release()
                muxer.release()
            }
        }

        /** Source of PCM bytes, chunk by chunk. */
        private interface PcmSource {
            /** Next [maxBytes] of PCM, or null when exhausted. */
            fun next(maxBytes: Int): ByteArray?
        }

        private fun ByteArrayPcmSource(bytes: ByteArray): PcmSource = object : PcmSource {
            var off = 0
            override fun next(maxBytes: Int): ByteArray? {
                if (off >= bytes.size) return null
                val n = minOf(maxBytes, bytes.size - off)
                val out = bytes.copyOfRange(off, off + n)
                off += n
                return out
            }
        }
    }
}