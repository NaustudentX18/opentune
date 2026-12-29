package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.opentune.studio.SessionState
import app.opentune.studio.project.Project
import app.opentune.studio.project.ProjectStore
import app.opentune.studio.project.ProjectTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ProjectsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projects = remember { mutableStateListOf<File>() }
    var status by remember { mutableStateOf("") }

    fun refresh() {
        val dir = File(context.filesDir, "projects")
        projects.clear()
        if (dir.exists()) dir.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }?.forEach { projects.add(it) }
    }
    fun deleteProject(f: File) {
        try {
            if (f.exists()) f.delete()
            refresh()
            status = "Deleted project: ${f.name}"
        } catch (e: Exception) {
            status = "Delete failed: ${e.message}"
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Projects", style = MaterialTheme.typography.headlineMedium)

        Button(onClick = {
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) {
                        val dir = File(context.filesDir, "projects")
                        dir.mkdirs()
                        val f = File(dir, "session-${System.currentTimeMillis()}.json")
                        val tracks = SessionState.takes.map { ProjectTrack(it.name, it.absolutePath, app.opentune.studio.audio.core.EffectChain(emptyList())) }
                        ProjectStore.save(Project("session", tracks), f)
                        f
                    }
                    status = "Saved: ${file.name}"
                    refresh()
                } catch (e: Exception) {
                    status = "Save failed: ${e.message}"
                }
            }
        }) { Text("Save current session") }

        if (projects.isEmpty()) {
            Text("No saved projects yet.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                projects.forEach { f ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(f.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            scope.launch {
                                try {
                                    val project = withContext(Dispatchers.IO) { ProjectStore.load(f) }
                                    val existing = project.tracks.map { File(it.sourceFile) }.filter { it.isFile }
                                    val missing = project.tracks.size - existing.size
                                    SessionState.takes.clear()
                                    SessionState.takes.addAll(existing)
                                    SessionState.selected = SessionState.takes.firstOrNull()
                                    SessionState.persistSelection(context)
                                    status = if (missing > 0)
                                        "Loaded: ${project.name} (${"${project.tracks.size - missing}"} tracks, $missing missing)"
                                    else "Loaded: ${project.name} (${project.tracks.size} tracks)"
                                } catch (e: Exception) {
                                    status = "Load failed: ${e.message}"
                                }
                            }
                        }) { Text("Load") }
                        OutlinedButton(onClick = { deleteProject(f) }) { Text("Delete") }
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
