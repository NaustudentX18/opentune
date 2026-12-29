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
        val (samples, rate) = TarsosEngine.readWav(input)
        exportPcm(samples, rate, 1, output)
    }

    companion object {
        /**
         * Encode raw 16-bit LE PCM [samples] to an M4A file at [output].
         * Shared by the export UI and stem export (B1).
         */
        fun exportPcm(samples: List<Short>, sampleRate: Int, channels: Int, output: File) {
            output.parentFile?.mkdirs()
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()

                val pcmBytes = ByteArray(samples.size * 2)
                for ((i, s) in samples.withIndex()) {
                    pcmBytes[2 * i] = (s.toInt() and 0xff).toByte()
                    pcmBytes[2 * i + 1] = (s.toInt() shr 8 and 0xff).toByte()
                }
                val info = MediaCodec.BufferInfo()
                var offset = 0
                var inputDone = false
                var eosSeen = false
                var trackIndex = -1
                while (!eosSeen) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buf = codec.getInputBuffer(inIndex)!!
                            buf.clear()
                            val chunk = minOf(buf.capacity(), pcmBytes.size - offset)
                            if (chunk > 0) {
                                buf.put(pcmBytes, offset, chunk)
                                codec.queueInputBuffer(inIndex, 0, chunk, offset.toLong(), 0)
                                offset += chunk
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
    }
}