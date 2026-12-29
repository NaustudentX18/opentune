package app.opentune.studio.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import app.opentune.studio.audio.core.Dsp
import app.opentune.studio.project.MasterSettings
import app.opentune.studio.project.Project
import app.opentune.studio.project.ProjectStore
import app.opentune.studio.project.ProjectTrack
import java.io.File

/**
 * Observable studio session: the live track list with non-destructive mix
 * settings, master bus, selection, and project identity. Mutations autosave
 * to `filesDir/session.json` so a cold start resumes exactly where you left
 * off; explicit project files live in the caller-supplied projects dir.
 *
 * Mutations push a snapshot onto [undoStack] first. [undo]/[redo] restore that
 * snapshot, including renaming files back and pulling deleted takes out of
 * `filesDir/trash`. History and trash do not survive [restore] or [loadProject].
 */
class StudioSession(
    private val filesDir: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val tracks: SnapshotStateList<ProjectTrack> = mutableStateListOf()
    var selectedId: String? by mutableStateOf(null)
    var master: MasterSettings by mutableStateOf(MasterSettings())
    var projectName: String by mutableStateOf("Untitled")
    var currentProjectFile: File? by mutableStateOf(null)
    var canUndo: Boolean by mutableStateOf(false)
        private set
    var canRedo: Boolean by mutableStateOf(false)
        private set

    private val undoStack = UndoStack<Snapshot>()
    private var lastCoalesceKey: String? = null
    private var lastPushMs: Long = Long.MIN_VALUE

    val selectedTrack: ProjectTrack? get() = tracks.firstOrNull { it.id == selectedId }

    data class LoadResult(val project: Project, val loaded: Int, val missing: Int)

    private data class Snapshot(
        val tracks: List<ProjectTrack>,
        val master: MasterSettings,
        val projectName: String,
        val selectedId: String?,
    )

    fun select(id: String?) {
        selectedId = if (id != null && tracks.any { it.id == id }) id else null
    }

    /**
     * Cold start: restore `session.json` autosave if present (dropping tracks
     * whose files vanished), then add any take-*.wav / import-*.wav in
     * [filesDir] not already listed, then fix the selection.
     * Undo history does not survive a cold start; trash is purged.
     */
    fun restore() {
        purgeTrash()
        clearHistory()
        currentProjectFile = null
        val autosaveFile = File(filesDir, "session.json")
        if (autosaveFile.isFile) {
            runCatching {
                val p = ProjectStore.load(autosaveFile)
                tracks.clear()
                tracks.addAll(p.tracks.filter { File(it.sourceFile).isFile })
                master = p.master
                projectName = p.name
                currentProjectFile = p.projectFile?.let { File(it) }?.takeIf { it.isFile }
            }
        }
        val seen = tracks.map { File(it.sourceFile).absolutePath }.toMutableSet()
        val files = filesDir.listFiles { f ->
            f.isFile && f.name.endsWith(".wav") && (f.name.startsWith("take-") || f.name.startsWith("import-"))
        }?.sortedBy { it.name } ?: emptyList()
        for (f in files) {
            if (seen.add(f.absolutePath)) {
                tracks.add(
                    ProjectTrack(
                        id = ProjectTrack.newId(),
                        name = f.nameWithoutExtension,
                        sourceFile = f.absolutePath,
                        imported = f.name.startsWith("import-"),
                    )
                )
            }
        }
        if (tracks.none { it.id == selectedId }) selectedId = tracks.firstOrNull()?.id
        autosave()
    }

    fun addTake(file: File, name: String? = null, imported: Boolean = false): ProjectTrack {
        require(file.isFile) { "Take file does not exist: ${file.name}" }
        pushUndo()
        val track = ProjectTrack(
            id = ProjectTrack.newId(),
            name = name?.trim()?.ifEmpty { null } ?: file.nameWithoutExtension,
            sourceFile = file.absolutePath,
            imported = imported,
        )
        tracks.add(track)
        selectedId = track.id
        autosave()
        return track
    }

    /**
     * Remove a track. When [deleteFile] and the file lives inside [filesDir],
     * the file is moved to `filesDir/trash/<id>__<fileName>` (not deleted) so
     * [undo] can restore it. Files outside [filesDir] are never touched.
     */
    fun removeTrack(id: String, deleteFile: Boolean = true): Boolean {
        val track = tracks.firstOrNull { it.id == id } ?: return false
        pushUndo()
        tracks.remove(track)
        if (deleteFile) moveToTrash(track)
        if (selectedId == id) selectedId = tracks.firstOrNull()?.id
        autosave()
        return true
    }

    /**
     * Rename a track: sanitizes the name, renames the file on disk in place
     * (never moves it out of its dir) and updates name + sourceFile.
     * Returns false on empty name or when the target file already exists.
     * Undo renames the file back via snapshot reconciliation.
     */
    fun renameTrack(id: String, newName: String): Boolean {
        val idx = tracks.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val track = tracks[idx]
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val safe = trimmed.map { c -> if (c in "/\\:*?\"<>|" || c.code < 32) '_' else c }.joinToString("")
        if (safe == track.name) return true
        val src = File(track.sourceFile)
        val oldPath = src.absolutePath
        val ext = src.extension.ifEmpty { "wav" }
        val dir = src.parentFile ?: filesDir
        val target = File(dir, "$safe.$ext")
        if (target.absolutePath != oldPath && target.exists()) return false
        pushUndo()
        if (target.absolutePath != oldPath && !src.renameTo(target)) {
            undoStack.dropNewest()
            refreshUndoFlags()
            return false
        }
        tracks[idx] = track.copy(name = safe, sourceFile = target.absolutePath)
        if (target.absolutePath != oldPath) {
            ProjectStore.relinkSource(File(filesDir, "projects"), oldPath, target.absolutePath)
        }
        autosave()
        return true
    }

    fun updateTrack(
        id: String,
        coalesceKey: String? = null,
        transform: (ProjectTrack) -> ProjectTrack,
    ): Boolean {
        val idx = tracks.indexOfFirst { it.id == id }
        if (idx < 0) return false
        pushUndo(coalesceKey)
        val old = tracks[idx]
        tracks[idx] = transform(old).copy(id = old.id)
        autosave()
        return true
    }

    fun updateMaster(settings: MasterSettings, coalesceKey: String? = null) {
        pushUndo(coalesceKey)
        master = settings
        autosave()
    }

    /** Ids of tracks whose audio file is empty (legacy 44-byte WAVs, failed recordings). */
    fun emptyTakeIds(): List<String> = tracks.filter { isEmptyTake(File(it.sourceFile)) }.map { it.id }

    /** Remove tracks whose audio is empty; deletes their files when inside [filesDir]. */
    fun removeEmptyTakes(): Int {
        val empty = tracks.filter { isEmptyTake(File(it.sourceFile)) }
        if (empty.isEmpty()) return 0
        pushUndo()
        for (t in empty) {
            tracks.remove(t)
            val f = File(t.sourceFile)
            if (isInsideFilesDir(f)) runCatching { if (f.exists()) f.delete() }
        }
        if (tracks.none { it.id == selectedId }) selectedId = tracks.firstOrNull()?.id
        autosave()
        return empty.size
    }

    fun clearSession() {
        pushUndo()
        tracks.clear()
        selectedId = null
        master = MasterSettings()
        projectName = "Untitled"
        currentProjectFile = null
        autosave()
    }

    /** Restore the previous snapshot. Returns false when history is empty. */
    fun undo(): Boolean {
        val previous = undoStack.undo(capture()) ?: return false
        applySnapshot(previous)
        lastCoalesceKey = null
        autosave()
        refreshUndoFlags()
        return true
    }

    /** Re-apply the snapshot undone by [undo]. Returns false when there is nothing to redo. */
    fun redo(): Boolean {
        val next = undoStack.redo(capture()) ?: return false
        applySnapshot(next)
        lastCoalesceKey = null
        autosave()
        refreshUndoFlags()
        return true
    }

    fun toProject(): Project = Project(
        projectName,
        tracks.toList(),
        master,
        projectFile = currentProjectFile?.absolutePath,
    )

    fun saveProject(projectsDir: File): File {
        projectsDir.mkdirs()
        val existing = currentProjectFile
        val file = if (existing != null && existing.parentFile?.absolutePath == projectsDir.absolutePath) existing
        else File(projectsDir, "project-${System.currentTimeMillis()}.json")
        ProjectStore.save(toProject(), file)
        currentProjectFile = file
        autosave()
        return file
    }

    /** Load [file], keeping only tracks whose source file exists. Clears undo history and trash. */
    fun loadProject(file: File): LoadResult {
        val project = ProjectStore.load(file)
        clearHistory()
        purgeTrash()
        val existing = project.tracks.filter { File(it.sourceFile).isFile }
        tracks.clear()
        tracks.addAll(existing)
        master = project.master
        projectName = project.name
        currentProjectFile = file
        selectedId = tracks.firstOrNull()?.id
        autosave()
        return LoadResult(project, existing.size, project.tracks.size - existing.size)
    }

    fun autosave() {
        runCatching { ProjectStore.save(toProject(), File(filesDir, "session.json")) }
    }

    private fun capture(): Snapshot = Snapshot(tracks.toList(), master, projectName, selectedId)

    /**
     * Record state before a mutation. Slider drags that repeat [coalesceKey]
     * inside 400 ms share one history entry (the window is anchored to the
     * last real push, not each skipped update).
     */
    private fun pushUndo(coalesceKey: String? = null) {
        val now = nowMs()
        if (coalesceKey != null && coalesceKey == lastCoalesceKey && now - lastPushMs < 400L) return
        undoStack.push(capture())
        lastCoalesceKey = coalesceKey
        lastPushMs = now
        refreshUndoFlags()
    }

    private fun refreshUndoFlags() {
        canUndo = undoStack.canUndo
        canRedo = undoStack.canRedo
    }

    private fun clearHistory() {
        undoStack.clear()
        lastCoalesceKey = null
        refreshUndoFlags()
    }

    private fun applySnapshot(snap: Snapshot) {
        val targetIds = snap.tracks.mapTo(HashSet()) { it.id }
        for (target in snap.tracks) {
            val current = tracks.firstOrNull { it.id == target.id }
            reconcileFile(target)
            if (current != null && current.sourceFile != target.sourceFile) {
                ProjectStore.relinkSource(File(filesDir, "projects"), current.sourceFile, target.sourceFile)
            }
        }
        for (current in tracks.toList()) {
            if (current.id !in targetIds) moveToTrash(current)
        }
        tracks.clear()
        tracks.addAll(snap.tracks)
        master = snap.master
        projectName = snap.projectName
        selectedId = snap.selectedId
    }

    /**
     * Put [target]'s audio back where the snapshot says it lives: rename the
     * live file when this is an undo/redo of a rename, otherwise pull a
     * matching file out of trash. Metadata is applied even if the file cannot
     * be restored.
     */
    private fun reconcileFile(target: ProjectTrack) {
        val dest = File(target.sourceFile)
        if (dest.isFile) return
        val currentFile = tracks.firstOrNull { it.id == target.id }?.let { File(it.sourceFile) }
        if (currentFile != null && currentFile.isFile && currentFile.absolutePath != dest.absolutePath) {
            dest.parentFile?.mkdirs()
            if (!dest.exists()) moveFile(currentFile, dest)
        } else {
            restoreFromTrash(target.id, dest)
        }
    }

    private fun trashDir(): File = File(filesDir, "trash")

    private fun moveToTrash(track: ProjectTrack) {
        val f = File(track.sourceFile)
        if (!f.exists() || !isInsideFilesDir(f) || isInsideTrash(f)) return
        val trash = trashDir().apply { mkdirs() }
        val dest = File(trash, "${track.id}__${f.name}")
        moveFile(f, dest)
    }

    private fun restoreFromTrash(trackId: String, dest: File) {
        val trash = trashDir()
        if (!trash.isDirectory) return
        val prefix = "${trackId}__"
        val found = trash.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(prefix) } ?: return
        dest.parentFile?.mkdirs()
        if (dest.exists()) return
        moveFile(found, dest)
    }

    private fun moveFile(src: File, dest: File) {
        if (dest.exists()) dest.delete()
        if (src.renameTo(dest)) return
        runCatching {
            src.copyTo(dest, overwrite = true)
            src.delete()
        }
    }

    private fun purgeTrash() {
        val trash = trashDir()
        if (trash.exists()) trash.deleteRecursively()
    }

    private fun isInsideFilesDir(file: File): Boolean {
        return runCatching {
            val root = filesDir.canonicalPath + File.separator
            file.canonicalPath.startsWith(root)
        }.getOrDefault(false)
    }

    private fun isInsideTrash(file: File): Boolean {
        return runCatching {
            val root = trashDir().canonicalPath + File.separator
            file.canonicalPath.startsWith(root)
        }.getOrDefault(false)
    }

    companion object {
        /** True when [file] is missing, truncated, or contains no PCM samples (legacy 44-byte takes). */
        fun isEmptyTake(file: File): Boolean = runCatching {
            !file.isFile || file.length() <= 44L || Dsp.wavDataLength(file) <= 0
        }.getOrDefault(true)
    }
}
