package app.opentune.studio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.export.ProjectBundle
import app.opentune.studio.project.ProjectStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ProjectRow(
    val file: File,
    val name: String,
    val trackCount: Int,
    val modifiedMs: Long,
)

/**
 * Named project files in filesDir/projects. Save/load/rename/delete talk to
 * [ProjectStore] and the shared session; the live session autosave is separate.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen() {
    val context = LocalContext.current
    val session = App.session(context)
    val scope = rememberCoroutineScope()
    val projectsDir = File(context.filesDir, "projects")
    val rows = remember { mutableStateListOf<ProjectRow>() }

    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }

    var showSave by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ProjectRow?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ProjectRow?>(null) }
    var lastLoadMissing by remember { mutableStateOf(0) }

    fun sameFile(a: File?, b: File): Boolean =
        a != null && a.absolutePath == b.absolutePath

    fun refresh() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                projectsDir.mkdirs()
                val files = projectsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                    ?.toList()
                    .orEmpty()
                files.mapNotNull { file ->
                    runCatching {
                        val project = ProjectStore.load(file)
                        ProjectRow(file, project.name, project.tracks.size, file.lastModified())
                    }.getOrNull()
                }.sortedByDescending { it.modifiedMs }
            }
            rows.clear()
            rows.addAll(loaded)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val exportBundleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            statusError = false
            statusText = "Exporting bundle…"
            try {
                val project = session.toProject()
                val result = withContext(Dispatchers.IO) {
                    val tmp = File(context.cacheDir, "bundle-${System.currentTimeMillis()}.zip")
                    val exported = ProjectBundle.exportZip(project, tmp)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tmp.inputStream().use { it.copyTo(out) }
                    } ?: throw IOException("Could not write bundle")
                    tmp.delete()
                    exported
                }
                statusText = "Bundle exported (${result.tracksIncluded} tracks, ${result.missing} missing)"
                statusError = result.missing > 0
            } catch (e: Exception) {
                statusText = e.message ?: "Bundle export failed"
                statusError = true
            }
        }
    }

    val importBundleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            statusError = false
            statusText = "Importing bundle…"
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val ts = System.currentTimeMillis()
                    val tmp = File(context.cacheDir, "import-$ts.zip")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    } ?: throw IOException("Could not read bundle")
                    val dest = File(context.filesDir, "imports/bundle-$ts")
                    val imported = ProjectBundle.importZip(tmp, dest)
                    tmp.delete()
                    projectsDir.mkdirs()
                    val json = File(projectsDir, "project-$ts.json")
                    ProjectStore.save(imported.project, json)
                    json to imported
                }
                val (json, imported) = loaded
                val result = session.loadProject(json)
                lastLoadMissing = imported.missing
                statusText = "Loaded ${imported.project.name} (${imported.tracksRestored} tracks, ${imported.missing} missing)"
                statusError = imported.missing > 0 || result.missing > 0
                refresh()
            } catch (e: Exception) {
                statusText = e.message ?: "Bundle import failed"
                statusError = true
            }
        }
    }

    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val editingFile = session.currentProjectFile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Projects", style = MaterialTheme.typography.headlineSmall)
        Text(
            buildString {
                append("Editing: ${session.projectName}")
                editingFile?.name?.let { append(" · $it") }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = {
                saveName = if (session.projectName != "Untitled") session.projectName else "My Song"
                showSave = true
            }) { Text("Save project") }
            OutlinedButton(onClick = { showNew = true }) { Text("New session") }
            OutlinedButton(onClick = {
                val base = session.projectName.replace(Regex("[\\\\/]"), "").ifBlank { "project" }
                exportBundleLauncher.launch("$base-bundle.zip")
            }) { Text("Export bundle") }
            OutlinedButton(onClick = {
                importBundleLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            }) { Text("Import bundle") }
            if (lastLoadMissing > 0) {
                OutlinedButton(onClick = {
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) {
                                session.saveProject(projectsDir)
                            }
                            lastLoadMissing = 0
                            statusText = "Saved repaired project: ${file.name}"
                            statusError = false
                            refresh()
                        } catch (e: Exception) {
                            statusText = e.message ?: "Repair save failed"
                            statusError = true
                        }
                    }
                }) { Text("Save repaired project") }
            }
        }

        if (rows.isEmpty()) {
            EmptyState(
                title = "No saved projects",
                subtitle = "Save your current session to revisit it later.",
            )
        } else {
            rows.forEach { row ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(row.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${row.trackCount} tracks · ${dateFormat.format(Date(row.modifiedMs))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            session.loadProject(row.file)
                                        }
                                        lastLoadMissing = result.missing
                                        statusText =
                                            "Loaded: ${result.project.name} (${result.loaded} tracks, ${result.missing} missing)"
                                        statusError = result.missing > 0
                                        refresh()
                                    } catch (e: Exception) {
                                        statusText = e.message ?: "Load failed"
                                        statusError = true
                                    }
                                }
                            }) { Text("Load") }
                            OutlinedButton(onClick = {
                                renameValue = row.name
                                renameTarget = row
                            }) { Text("Rename") }
                            OutlinedButton(onClick = { deleteTarget = row }) { Text("Delete") }
                        }
                    }
                }
            }
        }

        statusText?.let { StatusBanner(it, isError = statusError) }
    }

    if (showSave) {
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save project") },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = saveName.trim()
                    if (newName.isEmpty()) return@TextButton
                    session.projectName = newName
                    showSave = false
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) {
                                session.saveProject(projectsDir)
                            }
                            statusText = "Saved: ${file.name}"
                            statusError = false
                            refresh()
                        } catch (e: Exception) {
                            statusText = e.message ?: "Save failed"
                            statusError = true
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSave = false }) { Text("Cancel") }
            },
        )
    }

    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New session") },
            text = { Text("Clear the current tracks and start untitled? Unsaved mixer edits stay only in the autosave until you save a project.") },
            confirmButton = {
                TextButton(onClick = {
                    session.clearSession()
                    statusText = "New session started"
                    statusError = false
                    showNew = false
                    refresh()
                }) { Text("Start fresh") }
            },
            dismissButton = {
                TextButton(onClick = { showNew = false }) { Text("Cancel") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename project") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = renameValue.trim()
                    if (newName.isEmpty()) return@TextButton
                    val file = target.file
                    renameTarget = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val updated = ProjectStore.load(file).copy(name = newName)
                                ProjectStore.save(updated, file)
                            }
                            if (sameFile(session.currentProjectFile, file)) {
                                session.projectName = newName
                            }
                            statusText = "Renamed: $newName"
                            statusError = false
                            refresh()
                        } catch (e: Exception) {
                            statusText = e.message ?: "Rename failed"
                            statusError = true
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete project") },
            text = { Text("Delete \"${target.name}\"? This removes the project file, not the take audio.") },
            confirmButton = {
                TextButton(onClick = {
                    val file = target.file
                    deleteTarget = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { file.delete() }
                        if (sameFile(session.currentProjectFile, file)) {
                            session.currentProjectFile = null
                        }
                        statusText = if (deleted) "Deleted: ${target.name}" else "Could not delete ${target.name}"
                        statusError = !deleted
                        refresh()
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }
}
