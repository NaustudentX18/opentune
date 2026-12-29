package app.opentune.studio.session

/**
 * Bounded undo/redo history. [push] records the state *before* a mutation and
 * drops the redo future. [undo]/[redo] exchange that state with the caller's
 * current value. Oldest entries fall off once [maxDepth] is exceeded.
 */
class UndoStack<T>(private val maxDepth: Int = 50) {
    private val past = ArrayList<T>()
    private val future = ArrayList<T>()

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun push(state: T) {
        past.add(state)
        while (past.size > maxDepth) past.removeAt(0)
        future.clear()
    }

    fun undo(current: T): T? {
        if (past.isEmpty()) return null
        val previous = past.removeAt(past.lastIndex)
        future.add(current)
        return previous
    }

    fun redo(current: T): T? {
        if (future.isEmpty()) return null
        val next = future.removeAt(future.lastIndex)
        past.add(current)
        return next
    }

    fun clear() {
        past.clear()
        future.clear()
    }

    /** Drops the newest past entry after a push whose mutation could not commit. */
    internal fun dropNewest() {
        if (past.isNotEmpty()) past.removeAt(past.lastIndex)
    }
}
