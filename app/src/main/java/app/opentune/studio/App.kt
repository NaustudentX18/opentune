package app.opentune.studio

import android.content.Context
import app.opentune.studio.audio.core.AudioEngine
import app.opentune.studio.audio.tarsos.TarsosEngine
import java.io.File

/**
 * Single app-lifetime engine. Shared by every screen so playback/effects
 * act on the same takes the recorder writes.
 */
object App {
    @Volatile
    private var engine: AudioEngine? = null

    fun engine(context: Context): AudioEngine {
        return engine ?: synchronized(this) {
            engine ?: TarsosEngine().also { engine = it }
        }
    }
}

/**
 * Shared mutable session state: the takes available in the app, and the
 * mixer's current selection. Plain object — v0.x scope.
 */
object SessionState {
    val takes = mutableListOf<File>()

    /** Currently selected track in the mixer/export/mastering flows. */
    var selected: File? = null

    private var scanned = false

    /**
     * Populate [takes] from the app's files dir (cold-start recovery),
     * then restore the last-open selection if its file still exists.
     */
    fun scanExisting(context: Context) {
        if (scanned) return
        scanned = true
        val dir = context.filesDir
        dir.listFiles { f -> f.isFile && f.name.startsWith("take-") && f.name.endsWith(".wav") }
            ?.sortedBy { it.name }
            ?.forEach { takes.add(it) }
        selected = takes.firstOrNull()
        restoreLastSelection(context)
    }

    /** Remember the currently selected take across cold starts. */
    fun persistSelection(context: Context) {
        val sel = selected
        if (sel == null) return
        try {
            val prefs = context.getSharedPreferences("opentune", Context.MODE_PRIVATE)
            prefs.edit().putString("last_selection", sel.absolutePath).apply()
        } catch (_: Exception) {
            // Best-effort: a missing pref just means no restore on next launch.
        }
    }

    private fun restoreLastSelection(context: Context) {
        try {
            val prefs = context.getSharedPreferences("opentune", Context.MODE_PRIVATE)
            val path = prefs.getString("last_selection", null) ?: return
            val f = File(path)
            if (f.isFile) selected = f
        } catch (_: Exception) {
        }
    }
}