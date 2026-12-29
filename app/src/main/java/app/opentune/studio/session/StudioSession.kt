package app.opentune.studio.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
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
 */
class StudioSession(private val filesDir: File) {
    val tracks: SnapshotStateList<ProjectTrack> = mutableStateListOf()
    var selectedId: String? by mutableStateOf(null)
    var master: MasterSettings by mutableStateOf(MasterSettings())
    var projectName: String by mutableStateOf("Untitled")
    var currentProjectFile: File? by mutableStateOf(null)

    val selectedTrack: ProjectTrack? get() = tracks.firstOrNull { it.id == selectedId }

    data class LoadResult(val project: Project, val loaded: Int, val missing: Int)

    fun select(id: String?) {
        selectedId = if (id != null && tracks.any { it.id == id }) id else null
    }

    /**
     * Cold start: restore `session.json` autosave if present (dropping tracks
     * whose files vanished), then add any take-*.wav / import-*.wav in
     * [filesDir] not already listed, then fix the selection.
     */
    fun restore() {
        val autosaveFile = File(filesDir, "session.json")
        if (autosaveFile.isFile) {
            runCatching {
                val p = ProjectStore.load(autosaveFile)
                tracks.clear()
                tracks.addAll(p.tracks.filter { File(it.sourceFile).isFile })
                master = p.master
                projectName = p.name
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

    fun removeTrack(id: String, deleteFile: Boolean = true): Boolean {
        val track = tracks.firstOrNull { it.id == id } ?: return false
        tracks.remove(track)
        if (deleteFile) {
            val f = File(track.sourceFile)
            if (isInsideFilesDir(f)) runCatching { if (f.exists()) f.delete() }
        }
        if (selectedId == id) selectedId = tracks.firstOrNull()?.id
        autosave()
        return true
    }

    /**
     * Rename a track: sanitizes the name, renames the file on disk in place
     * (never moves it out of its dir) and updates name + sourceFile.
     * Returns false on empty name or when the target file already exists.
     */
    fun renameTrack(id: String, newName: String): Boolean {
        val track = tracks.firstOrNull { it.id == id } ?: return false
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val safe = trimmed.map { c -> if (c in "/\\:*?\"<>|" || c.code < 32) '_' else c }.joinToString("")
        if (safe == track.name) return true
        val src = File(track.sourceFile)
        val ext = src.extension.ifEmpty { "wav" }
        val dir = src.parentFile ?: filesDir
        val target = File(dir, "$safe.$ext")
        if (target.absolutePath != src.absolutePath) {
            if (target.exists()) return false
            if (!src.renameTo(target)) return false
        }
        updateTrack(id) { it.copy(name = safe, sourceFile = target.absolutePath) }
        return true
    }

    fun updateTrack(id: String, transform: (ProjectTrack) -> ProjectTrack): Boolean {
        val idx = tracks.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = tracks[idx]
        tracks[idx] = transform(old).copy(id = old.id)
        autosave()
        return true
    }

    fun updateMaster(settings: MasterSettings) {
        master = settings
        autosave()
    }

    fun clearSession() {
        tracks.clear()
        selectedId = null
        master = MasterSettings()
        projectName = "Untitled"
        currentProjectFile = null
        autosave()
    }

    fun toProject(): Project = Project(projectName, tracks.toList(), master)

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

    /** Load [file], keeping only tracks whose source file exists. */
    fun loadProject(file: File): LoadResult {
        val project = ProjectStore.load(file)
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

    private fun isInsideFilesDir(file: File): Boolean {
        return runCatching {
            val root = filesDir.canonicalPath + File.separator
            file.canonicalPath.startsWith(root)
        }.getOrDefault(false)
    }
}
