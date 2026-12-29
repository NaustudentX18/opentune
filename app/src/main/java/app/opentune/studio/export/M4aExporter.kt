package app.opentune.studio.export

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import app.opentune.studio.audio.core.AudioExporter
import app.opentune.studio.audio.core.ExportFormat
import java.io.File
import java.nio.ByteBuffer

/**
 * M4A/AAC export via Android MediaCodec. Requires an input file with PCM
 * (WAV) that we encode to AAC and mux into MP4/M4A.
 */
class M4aExporter : AudioExporter {
    override val format = ExportFormat.M4A

    override fun export(input: File, output: File) {
        // Read PCM from WAV, encode AAC, mux into M4A.
        val pcm = app.opentune.studio.audio.tarsos.TarsosEngine.readWav(input)
        val samples = pcm.first
        val rate = pcm.second
        val channelCount = 1

        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channelCount)
        fmt.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_AAC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val trackFormat = codec.getOutputFormat(0)
        val trackIndex = muxer.addTrack(trackFormat)
        muxer.start()

        val bufSize = samples.size * 2
        val inputBuf = codec.getInputBuffer(0)!!
        val info = MediaCodec.BufferInfo()
        val chunkSize = 4096
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(offset + chunkSize, samples.size)
            inputBuf.clear()
            for (i in offset until end) inputBuf.putShort(samples[i])
            inputBuf.position(0)
            val inIndex = codec.dequeueInputBuffer(-1)
            if (inIndex >= 0) {
                codec.queueInputBuffer(inIndex, 0, bufSize, offset.toLong(), 0)
            }
            offset = end
        }
        codec.queueInputBuffer(codec.dequeueInputBuffer(-1), 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)

        var eos = false
        while (!eos) {
            val outIndex = codec.dequeueOutputBuffer(info, -1)
            if (outIndex >= 0) {
                val buf = codec.getOutputBuffer(outIndex)!!
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                muxer.writeSampleData(trackIndex, buf, info)
                codec.releaseOutputBuffer(outIndex, false)
                eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            } else if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                // keep waiting
            }
        }
        codec.stop(); codec.release()
        muxer.stop(); muxer.release()
    }
}