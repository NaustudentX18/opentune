package app.opentune.studio.audio.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import app.opentune.studio.audio.core.AudioEngine
import app.opentune.studio.audio.core.Dsp
import app.opentune.studio.playback.PlaybackService
import app.opentune.studio.playback.RecordingService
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
 *
 * Audio focus: [play] requests AUDIOFOCUS_GAIN (USAGE_MEDIA / MUSIC).
 * AUDIOFOCUS_LOSS and AUDIOFOCUS_LOSS_TRANSIENT call [stopPlayback].
 * AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK lowers the playback track to 0.2
 * (restored on AUDIOFOCUS_GAIN) instead of stopping. Focus request, abandon,
 * and loss are logged under tag OpenTuneAudioFocus.
 */
class AndroidAudioEngine(
    context: Context,
    private val tmpDir: File,
) : AudioEngine {

    private val appContext = context.applicationContext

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

    // Second voice: metronome loop. Never touches the record path or playGeneration.
    @Volatile
    private var clickGeneration = 0
    @Volatile
    private var clickThread: Thread? = null
    @Volatile
    private var clickTrack: AudioTrack? = null

    private val peakScaled = AtomicInteger(0)

    private var focusRequest: AudioFocusRequest? = null
    private var ducked = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        Log.i(FOCUS_TAG, "loss/change=$change")
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> stopPlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Duck rather than stop: playback continues at 20% volume.
                ducked = true
                currentTrack?.setVolume(DUCK_VOLUME)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                ducked = false
                currentTrack?.setVolume(1f)
            }
        }
    }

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
        // After the lock, and only if capture is actually running (not count-in,
        // not a failed AudioRecord start).
        if (recording) RecordingService.start(appContext)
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
        RecordingService.stop(appContext)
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
    override fun play(file: File, foreground: Boolean, onComplete: (() -> Unit)?) {
        stopPlayback()
        if (foreground) requestAudioFocus()
        try {
            startPlayback(file, foreground, onComplete)
        } catch (t: Throwable) {
            if (foreground) abandonAudioFocus()
            PlaybackService.stop(appContext)
            throw t
        }
    }

    private fun startPlayback(file: File, foreground: Boolean, onComplete: (() -> Unit)?) {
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
        synchronized(lock) {
            val generation = ++playGeneration
            currentTrack = track
            track.play()
            val t = Thread(
                { playLoop(track, file, offset, dataLen, generation, foreground, onComplete) },
                "opentune-play",
            )
            t.isDaemon = true
            playThread = t
            t.start()
        }
        if (ducked) track.setVolume(DUCK_VOLUME)
        if (foreground) PlaybackService.start(appContext, file.name)
    }

    override fun stopPlayback() {
        abandonAudioFocus()
        PlaybackService.stop(appContext)
        val t: Thread?
        val track: AudioTrack?
        synchronized(lock) {
            playGeneration++
            t = playThread
            track = currentTrack
            currentTrack = null
            playThread = null
        }
        releaseTrack(track)
        t?.join(300)
    }

    override fun startClickLoop(file: File) {
        stopClickLoop()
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
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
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
        synchronized(lock) {
            val generation = ++clickGeneration
            clickTrack = track
            track.play()
            val t = Thread({ clickLoop(track, file, offset, dataLen, generation) }, "opentune-click")
            t.isDaemon = true
            clickThread = t
            t.start()
        }
    }

    override fun stopClickLoop() {
        val t: Thread?
        val track: AudioTrack?
        synchronized(lock) {
            clickGeneration++
            t = clickThread
            track = clickTrack
            clickTrack = null
            clickThread = null
        }
        releaseTrack(track)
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
        stopClickLoop()
        RecordingService.stop(appContext)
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
        foreground: Boolean,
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
        } catch (e: Exception) {
            // Stop/cancel races (released track, closed file) end playback quietly.
        } finally {
            // The stopper releases the track when it bumps playGeneration;
            // only the owner of the current generation touches the AudioTrack.
            val stillCurrent: Boolean
            val wasCompleted: Boolean
            synchronized(lock) {
                if (playGeneration == generation) {
                    playThread = null
                    currentTrack = null
                    stillCurrent = true
                } else {
                    stillCurrent = false
                }
                wasCompleted = completed
            }
            if (stillCurrent) {
                releaseTrack(track)
                if (foreground) {
                    abandonAudioFocus()
                    PlaybackService.stop(appContext)
                }
                if (wasCompleted) onComplete?.invoke()
            }
        }
    }

    private fun clickLoop(
        track: AudioTrack,
        file: File,
        dataOffset: Long,
        dataLen: Int,
        generation: Int,
    ) {
        try {
            RandomAccessFile(file, "r").use { raf ->
                val frameBytes = if (track.channelCount > 1) 4 else 2
                val chunkBytes = 8192 - (8192 % frameBytes)
                val buf = ByteArray(chunkBytes)
                while (clickGeneration == generation) {
                    raf.seek(dataOffset)
                    var remaining = dataLen.toLong()
                    var aborted = false
                    while (remaining > 0 && clickGeneration == generation) {
                        val n = minOf(chunkBytes.toLong(), remaining).toInt()
                        var read = 0
                        while (read < n) {
                            val r = raf.read(buf, read, n - read)
                            if (r <= 0) break
                            read += r
                        }
                        if (read == 0) break
                        var written = 0
                        while (written < read && clickGeneration == generation) {
                            val w = track.write(buf, written, read - written)
                            if (w <= 0) {
                                aborted = true
                                break
                            }
                            written += w
                        }
                        if (written < read) {
                            aborted = true
                            break
                        }
                        remaining -= read
                    }
                    if (aborted || clickGeneration != generation) return
                    if (dataLen <= 0) return
                }
            }
        } catch (e: Exception) {
        } finally {
            val owned = synchronized(lock) {
                if (clickGeneration == generation) {
                    clickThread = null
                    clickTrack = null
                    true
                } else {
                    false
                }
            }
            if (owned) releaseTrack(track)
        }
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
        runCatching { track.release() }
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

    private fun requestAudioFocus() {
        val am = appContext.getSystemService(AudioManager::class.java) ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        val result = am.requestAudioFocus(req)
        focusRequest = req
        Log.i(FOCUS_TAG, "request result=$result")
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        focusRequest = null
        ducked = false
        val am = appContext.getSystemService(AudioManager::class.java) ?: return
        am.abandonAudioFocusRequest(req)
        Log.i(FOCUS_TAG, "abandon")
    }

    private fun closeQuietly(s: java.io.Closeable?) {
        try {
            s?.close()
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val FOCUS_TAG = "OpenTuneAudioFocus"
        const val DUCK_VOLUME = 0.2f
    }
}