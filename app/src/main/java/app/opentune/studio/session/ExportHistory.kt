package app.opentune.studio.session

import androidx.compose.runtime.mutableStateListOf
import java.io.File

/**
 * App-lifetime list of recent exports (newest first, capped at [MAX_ENTRIES]).
 * Lives outside the Export screen composable so switching tabs keeps history.
 */
object ExportHistory {
    data class Entry(val file: File, val mime: String)

    const val MAX_ENTRIES = 20

    private val items = mutableStateListOf<Entry>()

    val entries: List<Entry> get() = items

    fun add(file: File, mime: String) {
        items.add(0, Entry(file, mime))
        trim()
    }

    fun addAll(newEntries: List<Pair<File, String>>) {
        newEntries.forEachIndexed { idx, (file, mime) ->
            items.add(idx.coerceAtMost(items.size), Entry(file, mime))
        }
        trim()
    }

    fun clear() {
        items.clear()
    }

    private fun trim() {
        while (items.size > MAX_ENTRIES) items.removeAt(items.lastIndex)
    }
}
