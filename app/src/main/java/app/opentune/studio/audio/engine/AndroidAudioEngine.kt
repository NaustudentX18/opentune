package app.opentune.studio.audio.engine

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import app.opentune.studio.audio.core.AudioEngine
import app.opentune.studio.audio.core.Dsp
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android implementation of [AudioEngine]: streaming capture to disk via
 * [AudioRecord] and streaming playback via [AudioTrack]. Both run on
 * daemon threads so the caller's thread is never blocked.
 *
 * All public state transitions are serialized on [lock]; background threads
 * only publish values through atomics / volatile state so they can finish
 * concurrently with a new recording or playback.
 */
class AndroidAudioEngine(private val tmpDir: File) : AudioEngine {

    private val lock = Any()

    @Volatile
    private var recording = false

    private var audioRecord: AudioRecord? = null
    private var recordOut: BufferedOutputStream? = null
    private var recordThread: Thread? = null
    private var recordTempFile: File? = null

    @Volatile
    private var playGeneration = 0
    @Volatile
    private var playThread: Thread? = null
    @Volatile
    private var currentTrack: AudioTrack? = null

    private val peakScaled = AtomicInteger(0)

    override val isRecording: Boolean get() = recording
    override val isPlaying: Boolean get() = playThread != null

    /** Peak input level 0..1 of the active recording; 0 when idle. */
    override val recordingPeak: Float get() = peakScaled.get() / 1_000_000f

    override fun startRecording(sampleRate: Int) {
        synchronized(lock) {
            if (recording) return
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufBytes = maxOf(minBuf, sampleRate * 2)
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufBytes,
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                try {
                    record.release()
                } catch (_: RuntimeException) {
                }
                throw IllegalStateException("AudioRecord init failed")
            }
            tmpDir.mkdirs()
            val temp = File(tmpDir, "recording-tmp.wav")
            val stream = BufferedOutputStream(java.io.FileOutputStream(temp))
            writeWavPlaceholder(stream, sampleRate)
            audioRecord = record
            recordOut = stream
            recordTempFile = temp
            peakScaled.set(0)
            recording = true
            var started = false
            try {
                record.startRecording()
                started = true
            } finally {
                if (!started) {
                    // Clean up so the engine stays usable after a failed start.
                    closeQuietly(recordOut)
                    recordOut = null
                    recordTempFile?.delete()
                    recordTempFile = null
                    record.release()
                    audioRecord = null
                    recording = false
                }
            }
            val t = Thread({ recordLoop(record, temp) }, "opentune-record")
            t.isDaemon = true
            recordThread = t
            t.start()
        }
    }

    override fun stopRecording(outDir: File): File {
        var temp: File? = null
        synchronized(lock) {
            if (!recording) throw IllegalStateException("Not recording")
            recording = false
            val record = audioRecord
            audioRecord = null
            temp = recordTempFile
            recordTempFile = null
            peakScaled.set(0)
            try {
                record?.stop()
            } catch (_: RuntimeException) {
            }
            recordThread?.join(2000)
            recordThread = null
            try {
                record?.release()
            } catch (_: RuntimeException) {
            }
            closeQuietly(recordOut)
            recordOut = null
        }
        // Header patch and final move happen outside the lock: they touch
        // only files owned by this call.
        val tmp = temp
        if (tmp == null || !tmp.isFile) {
            throw IllegalStateException("Not recording")
        }
        val dataBytes = (tmp.length() - 44).coerceAtLeast(0).toInt()
        RandomAccessFile(tmp, "rw").use { raf ->
            raf.seek(4)
            raf.write(intLE(36 + dataBytes))
            raf.seek(40)
            raf.write(intLE(dataBytes))
        }
        outDir.mkdirs()
        val out = File(outDir, "take-${System.currentTimeMillis()}.wav")
        if (tmp.renameTo(out)) {
            return out
        }
        tmp.copyTo(out, overwrite = true)
        tmp.delete()
        return out
    }

    @SuppressLint("MissingPermission")
    override fun play(file: File, onComplete: (() -> Unit)?) {
        stopPlayback()
        val rate = Dsp.wavSampleRate(file)
        val channels = Dsp.wavChannels(file).coerceIn(1, 2)
        val offset = Dsp.wavDataOffset(file)
        val dataLen = Dsp.wavDataLength(file)
        val minBuf = AudioTrack.getMinBufferSize(
            rate,
            if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        currentTrack = track
        val generation = ++playGeneration
        track.play()
        val t = Thread({ playLoop(track, file, offset, dataLen, generation, onComplete) }, "opentune-play")
        t.isDaemon = true
        playThread = t
        t.start()
    }

    override fun stopPlayback() {
        val t: Thread?
        val track: AudioTrack?
        synchronized(lock) {
            playGeneration++
            t = playThread
            track = currentTrack
            currentTrack = null
            playThread = null
        }
        try {
            track?.pause()
        } catch (_: RuntimeException) {
        }
        try {
            track?.flush()
        } catch (_: RuntimeException) {
        }
        try {
            track?.stop()
        } catch (_: RuntimeException) {
        }
        try {
            track?.release()
        } catch (_: RuntimeException) {
        }
        t?.join(300)
    }

    override fun release() {
        synchronized(lock) {
            if (recording) {
                recording = false
                try {
                    audioRecord?.stop()
                } catch (_: RuntimeException) {
                }
                closeQuietly(recordOut)
                recordOut = null
                try {
                    audioRecord?.release()
                } catch (_: RuntimeException) {
                }
                audioRecord = null
                recordTempFile?.delete()
                recordTempFile = null
            }
        }
        stopPlayback()
    }

    // --- internals -------------------------------------------------------

    private fun recordLoop(record: AudioRecord, temp: File) {
        var out: BufferedOutputStream? = null
        try {
            out = recordOut
            if (out == null) return
            val shortsBuf = ShortArray(2048)
            var chunks = 0
            while (recording) {
                // ByteBuffer read is unsupported on many devices; ShortArray read always works.
                val n = record.read(shortsBuf, 0, shortsBuf.size)
                if (n < 0) break
                if (n == 0) {
                    try {
                        Thread.sleep(5)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                    continue
                }
                var maxAbs = 0
                for (i in 0 until n) {
                    val a = kotlin.math.abs(shortsBuf[i].toInt())
                    if (a > maxAbs) maxAbs = a
                }
                val scaled = maxAbs * 1_000_000 / 32768
                peakScaled.updateAndGet { cur -> if (scaled > cur) scaled else cur }
                for (i in 0 until n) {
                    val v = shortsBuf[i].toInt()
                    out.write(v and 0xff)
                    out.write((v shr 8) and 0xff)
                }
                chunks++
                if (chunks % 8 == 0) out.flush()
            }
            out.flush()
        } catch (_: IOException) {
            // Keep the recording state so stopRecording still finalizes the take.
        } finally {
            closeQuietly(out)
            synchronized(lock) {
                if (recordOut === out) recordOut = null
            }
        }
    }

    private fun playLoop(
        track: AudioTrack,
        file: File,
        dataOffset: Long,
        dataLen: Int,
        generation: Int,
        onComplete: (() -> Unit)?,
    ) {
        var completed = false
        try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(dataOffset)
                val frameBytes = if (track.channelCount > 1) 4 else 2
                val chunkBytes = 8192 - (8192 % frameBytes)
                val buf = ByteArray(chunkBytes)
                var remaining = dataLen.toLong()
                while (remaining > 0) {
                    if (playGeneration != generation) return
                    val n = minOf(chunkBytes.toLong(), remaining).toInt()
                    var read = 0
                    while (read < n) {
                        val r = raf.read(buf, read, n - read)
                        if (r <= 0) break
                        read += r
                    }
                    if (read == 0) break
                    if (playGeneration != generation) return
                    var written = 0
                    while (written < read) {
                        val w = track.write(buf, written, read - written)
                        if (w <= 0) break
                        written += w
                    }
                    if (written < read) break
                    remaining -= read
                }
                if (playGeneration == generation && remaining <= 0) {
                    completed = true
                }
            }
        } catch (_: IOException) {
        } finally {
            try {
                track.stop()
            } catch (_: RuntimeException) {
            }
            try {
                track.release()
            } catch (_: RuntimeException) {
            }
            val stillCurrent: Boolean
            val wasCompleted: Boolean
            synchronized(lock) {
                if (playGeneration == generation) {
                    playThread = null
                    stillCurrent = true
                } else {
                    stillCurrent = false
                }
                wasCompleted = completed
            }
            if (stillCurrent && wasCompleted) onComplete?.invoke()
        }
    }

    private fun writeWavPlaceholder(out: java.io.OutputStream, sampleRate: Int) {
        val byteRate = sampleRate * 2 // mono 16-bit
        out.write("RIFF".toByteArray())
        out.write(intLE(36))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intLE(16))
        out.write(shortLE(1)) // PCM
        out.write(shortLE(1)) // mono
        out.write(intLE(sampleRate))
        out.write(intLE(byteRate))
        out.write(shortLE(2)) // blockAlign
        out.write(shortLE(16)) // bitsPerSample
        out.write("data".toByteArray())
        out.write(intLE(0))
        out.flush()
    }

    private fun intLE(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(),
        ((v shr 8) and 0xff).toByte(),
        ((v shr 16) and 0xff).toByte(),
        ((v shr 24) and 0xff).toByte(),
    )

    private fun shortLE(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(),
        ((v shr 8) and 0xff).toByte(),
    )

    private fun closeQuietly(s: java.io.Closeable?) {
        try {
            s?.close()
        } catch (_: IOException) {
        }
    }
}