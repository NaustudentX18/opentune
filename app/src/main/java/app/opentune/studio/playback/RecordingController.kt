package app.opentune.studio.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.opentune.studio.App
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Single stop-and-save path for the recorder screen and the recording
 * notification. A second caller after capture has already stopped returns
 * null and does not add another take.
 */
object RecordingController {
    private val gate = Any()

    @Volatile
    var savedSeq: Int = 0
        private set

    @Volatile
    var lastSavedName: String? = null
        private set

    /**
     * Stop capture, stop any overdub/click voice, and add the take
     * (imported = false). Returns null when nothing was recording.
     */
    fun stopAndSave(context: Context): File? {
        val app = context.applicationContext
        val file = synchronized(gate) {
            val engine = App.engine(app)
            if (!engine.isRecording) return null
            val saved = engine.stopRecording(app.filesDir)
            runCatching { engine.stopPlayback() }
            runCatching { engine.stopClickLoop() }
            saved
        }
        addTakeOnMain(app, file)
        lastSavedName = file.name
        savedSeq++
        return file
    }

    private fun addTakeOnMain(app: Context, file: File) {
        val session = App.session(app)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            session.addTake(file, imported = false)
            return
        }
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                session.addTake(file, imported = false)
            } finally {
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
    }
}
