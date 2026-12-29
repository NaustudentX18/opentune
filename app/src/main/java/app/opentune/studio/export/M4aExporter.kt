package app.opentune.studio.export

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import app.opentune.studio.audio.core.AudioExporter
import app.opentune.studio.audio.core.Dsp
import app.opentune.studio.audio.core.ExportFormat
import java.io.File
import java.io.RandomAccessFile

/**
 * M4A/AAC export via Android MediaCodec: WAV PCM in, AAC-in-MP4 out.
 * Zero extra dependencies (platform encoder), honors the no-NDK stack.
 */
class M4aExporter : AudioExporter {
    override val format = ExportFormat.M4A

    override fun export(input: File, output: File) {
        exportStream(input, output, bitrate = 192_000)
    }

    fun export(input: File, output: File, bitrate: Int) {
        exportStream(input, output, bitrate = bitrate)
    }

    companion object {
        /**
         * Encode a WAV file to M4A by streaming: the input's data chunk is
         * read in chunks and fed to the encoder without ever holding the
         * whole PCM in memory. Avoids OOM on long takes (minutes+).
         */
        fun exportStream(
            input: File,
            output: File,
            bitrate: Int = 192_000,
            chunkSamples: Int = 64 * 1024,
        ) {
            require(input.isFile) { "Input file does not exist: ${input.name}" }
            val sampleRate = Dsp.wavSampleRate(input)
            val channels = Dsp.wavChannels(input).coerceIn(1, 2)
            val dataOffset = Dsp.wavDataOffset(input)
            val dataLen = Dsp.wavDataLength(input).toLong()
            require(dataLen > 0) { "Cannot export empty audio: ${input.name} has no samples" }
            output.parentFile?.mkdirs()
            val frameBytes = 2 * channels
            val chunkBytes = (chunkSamples.coerceAtLeast(1) * frameBytes).coerceAtLeast(frameBytes)
            encodeWithSource(
                PcmFileSource(input, dataOffset, dataLen, frameBytes),
                sampleRate,
                channels,
                output,
                bitrate,
                chunkBytes,
            )
        }

        /** Core encoder loop: feed [src] chunk-by-chunk into AAC, mux to [output]. */
        private fun encodeWithSource(
            src: PcmSource,
            sampleRate: Int,
            channels: Int,
            output: File,
            bitrate: Int,
            chunkBytes: Int,
        ) {
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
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
                            val chunk = src.next(minOf(buf.capacity(), chunkBytes))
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

        /**
         * Reads [totalBytes] from [file] starting at [dataOffset], one open
         * RandomAccessFile for the whole export, advancing as chunks are
         * consumed. Reads are aligned to [frameBytes] so samples are never
         * split across chunks.
         */
        private class PcmFileSource(
            private val file: File,
            private val dataOffset: Long,
            private val totalBytes: Long,
            private val frameBytes: Int,
        ) : PcmSource {
            private var raf: RandomAccessFile? = null
            private var offset = 0L

            override fun next(maxBytes: Int): ByteArray? {
                if (offset >= totalBytes) {
                    close()
                    return null
                }
                val remaining = totalBytes - offset
                val maxAligned = (maxBytes / frameBytes) * frameBytes
                val n = minOf(maxAligned.toLong(), remaining).toInt()
                if (n <= 0) return null
                try {
                    val f = raf ?: RandomAccessFile(file, "r").also { raf = it }
                    f.seek(dataOffset + offset)
                    val b = ByteArray(n)
                    var read = 0
                    while (read < n) {
                        val r = f.read(b, read, n - read)
                        if (r <= 0) break
                        read += r
                    }
                    if (read < n) {
                        close()
                        return if (read > 0) b.copyOf(read) else null // truncated file: stop
                    }
                    offset += n
                    return b
                } catch (_: java.io.IOException) {
                    close()
                    return null
                }
            }

            private fun close() {
                try {
                    raf?.close()
                } catch (_: java.io.IOException) {
                }
                raf = null
            }
        }
    }
}