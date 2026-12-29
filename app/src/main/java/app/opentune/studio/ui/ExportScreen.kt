package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opentune.studio.App
import app.opentune.studio.SessionState
import app.opentune.studio.export.M4aExporter
import app.opentune.studio.export.WavExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ExportScreen() {
    val context = LocalContext.current
    val engine = remember { App.engine(context) }
    val scope = rememberCoroutineScope()
    var takes by remember { mutableStateOf(SessionState.takes.toList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { takes = SessionState.takes.toList() }

    fun exportAs(mime: String, name: String) {
        val sel = SessionState.selected
        if (sel == null) {
            status = "Select a take first (Recorder or Mixer tab)"
            return
        }
        busy = true
        status = "Exporting..."
        scope.launch {
            try {
                val out = withContext(Dispatchers.IO) {
                    val dir = File(context.filesDir, "exports")
                    val f = File(dir, "${sel.nameWithoutExtension}.$name")
                    when (name) {
                        "m4a" -> M4aExporter().export(sel, f)
                        else -> WavExporter().export(sel, f)
                    }
                    f
                }
                ShareUtils.shareFile(context, out, mime)
                status = "Exported: ${out.name}"
            } catch (e: Exception) {
                status = "Export failed: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Export", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (SessionState.selected != null) "Selected: ${SessionState.selected!!.name}" else "No take selected yet.",
            style = MaterialTheme.typography.bodyMedium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy && SessionState.selected != null, onClick = {
                exportAs("audio/wav", "wav")
            }) { Text("Export WAV") }
            Button(enabled = !busy && SessionState.selected != null, onClick = {
                exportAs("audio/mp4", "m4a")
            }) { Text("Export M4A") }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text("MP3 needs a third-party encoder; M4A (AAC) is the compressed export here.", style = MaterialTheme.typography.bodySmall)
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
