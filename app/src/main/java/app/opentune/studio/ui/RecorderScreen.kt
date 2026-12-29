package app.opentune.studio.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.opentune.studio.audio.tarsos.TarsosEngine
import kotlinx.coroutines.launch

@Composable
fun RecorderScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { TarsosEngine() }
    var isRecording by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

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

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Recorder", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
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
            scope.launch {
                val out = engine.stopRecording(context.filesDir)
                status = "Saved: ${out.name}"
                isRecording = false
            }
        }) {
            Text("Stop & Save")
        }
        if (status.isNotEmpty()) Text(status)
    }
}