package app.opentune.studio.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.opentune.studio.App
import app.opentune.studio.SessionState
import java.io.File

@Composable
fun RecorderScreen() {
    val context = LocalContext.current
    val engine = remember { App.engine(context) }
    var isRecording by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var playingFile by remember { mutableStateOf<File?>(null) }
    val takes = remember { mutableStateListOf<File>() }
    LaunchedEffect(Unit) { takes.addAll(SessionState.takes) }

    DisposableEffect(Unit) {
        onDispose {
            if (!isRecording) engine.stopPlayback()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            engine.startRecording(44100)
            isRecording = true
            status = "Recording..."
        } else {
            status = "Microphone permission denied"
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Recorder", style = MaterialTheme.typography.headlineMedium)
        Button(onClick = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                engine.startRecording(44100)
                isRecording = true
                status = "Recording..."
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) {
            Text(if (isRecording) "Recording..." else "Start Recording")
        }
        Button(onClick = {
            if (isRecording) {
                val out = engine.stopRecording(context.filesDir)
                SessionState.takes.add(out)
                takes.add(out)
                SessionState.selected = out
                SessionState.persistSelection(context)
                status = "Saved: ${out.name}"
                isRecording = false
            }
        }) {
            Text("Stop & Save")
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)

        if (takes.isNotEmpty()) {
            Text("Takes", style = MaterialTheme.typography.titleMedium)
            takes.forEach { f ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = {
                            engine.play(f)
                            playingFile = f
                        }) { Text("Play") }
                        if (playingFile == f) {
                            Button(onClick = {
                                engine.stopPlayback()
                                playingFile = null
                            }) { Text("Stop") }
                        }
                        Button(onClick = {
                            SessionState.selected = f
                            SessionState.persistSelection(context)
                            status = "Selected: ${f.name}"
                        }) { Text(if (SessionState.selected == f) "Selected" else "Select") }
                        OutlinedButton(onClick = {
                            try {
                                if (f.exists()) f.delete()
                                SessionState.takes.remove(f)
                                takes.remove(f)
                                if (SessionState.selected == f) {
                                    SessionState.selected = SessionState.takes.firstOrNull()
                                    SessionState.persistSelection(context)
                                }
                                status = "Deleted: ${f.name}"
                            } catch (e: Exception) {
                                status = "Delete failed: ${e.message}"
                            }
                        }) { Text("Delete") }
                    }
                }
            }
        }
    }
}
