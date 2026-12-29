package app.opentune.studio

import android.content.Context
import app.opentune.studio.audio.core.AudioEngine
import app.opentune.studio.audio.engine.AndroidAudioEngine
import app.opentune.studio.session.StudioSession

/**
 * Single app-lifetime engine and session, shared by every screen so playback,
 * mixing and project state act on the same takes.
 */
object App {
    @Volatile
    private var engineRef: AudioEngine? = null

    @Volatile
    private var sessionRef: StudioSession? = null

    fun engine(context: Context): AudioEngine {
        return engineRef ?: synchronized(this) {
            engineRef ?: AndroidAudioEngine(
                context.applicationContext,
                java.io.File(context.applicationContext.cacheDir, "recording"),
            ).also { engineRef = it }
        }
    }

    /** App-lifetime session; restored once from disk (autosave + take scan). */
    fun session(context: Context): StudioSession {
        return sessionRef ?: synchronized(this) {
            sessionRef ?: StudioSession(context.applicationContext.filesDir).also {
                it.restore()
                sessionRef = it
            }
        }
    }
}
